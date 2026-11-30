// Bridge where Cesium Native loads and selects tiles and Java draws them.
#include "sa_cesium.h"
#include <filesystem>
#include <cstdlib>

#include <Cesium3DTilesContent/registerAllTileContentTypes.h>
#include <Cesium3DTilesSelection/EllipsoidTilesetLoader.h>
#include <Cesium3DTilesSelection/IPrepareRendererResources.h>
#include <Cesium3DTilesSelection/Tile.h>
#include <Cesium3DTilesSelection/TileContent.h>
#include <Cesium3DTilesSelection/TileLoadResult.h>
#include <Cesium3DTilesSelection/Tileset.h>
#include <Cesium3DTilesSelection/TilesetExternals.h>
#include <Cesium3DTilesSelection/TilesetOptions.h>
#include <Cesium3DTilesSelection/TilesetViewGroup.h>
#include <Cesium3DTilesSelection/ViewState.h>
#include <Cesium3DTilesSelection/ViewUpdateResult.h>
#include <CesiumAsync/AsyncSystem.h>
#include <CesiumAsync/CachingAssetAccessor.h>
#include <CesiumAsync/GunzipAssetAccessor.h>
#include <CesiumAsync/HttpHeaders.h>
#include <CesiumAsync/IAssetRequest.h>
#include <CesiumAsync/IAssetResponse.h>
#include <CesiumAsync/ITaskProcessor.h>
#include <CesiumAsync/SqliteCache.h>
#include <CesiumCurl/CurlAssetAccessor.h>
#include <CesiumGeometry/QuadtreeTilingScheme.h>
#include <CesiumGeometry/Transforms.h>
#include <CesiumGeospatial/Ellipsoid.h>
#include <CesiumGeospatial/GeographicProjection.h>
#include <CesiumGeospatial/WebMercatorProjection.h>
#include <CesiumGltf/AccessorUtility.h>
#include <CesiumGltf/AccessorView.h>
#include <CesiumGltf/Model.h>
#include <CesiumGltfContent/GltfUtilities.h>
#include <CesiumRasterOverlays/AzureMapsRasterOverlay.h>
#include <CesiumRasterOverlays/BingMapsRasterOverlay.h>
#include <CesiumRasterOverlays/GoogleMapTilesRasterOverlay.h>
#include <CesiumRasterOverlays/IonRasterOverlay.h>
#include <CesiumRasterOverlays/RasterOverlayTile.h>
#include <CesiumRasterOverlays/TileMapServiceRasterOverlay.h>
#include <CesiumRasterOverlays/UrlTemplateRasterOverlay.h>
#include <CesiumRasterOverlays/WebMapServiceRasterOverlay.h>
#include <CesiumRasterOverlays/WebMapTileServiceRasterOverlay.h>
#include <CesiumUtility/CreditSystem.h>
#include <CesiumUtility/IntrusivePointer.h>

#include <spdlog/spdlog.h>

#include <algorithm>
#include <atomic>
#include <condition_variable>
#include <cstring>
#include <deque>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

using namespace Cesium3DTilesSelection;
using namespace CesiumAsync;
using namespace CesiumRasterOverlays;
using CesiumUtility::IntrusivePointer;

static_assert(sizeof(sa_primitive) == 232, "sa_primitive layout changed: update the Java side");
static_assert(sizeof(sa_event) == 88, "sa_event layout changed: update the Java side");
static_assert(sizeof(sa_overlay_desc) == 104, "sa_overlay_desc layout changed: update the Java side");

namespace {

thread_local std::string g_lastError;

void setError(std::string msg) { g_lastError = std::move(msg); }

std::string str(const char* s) { return s ? std::string(s) : std::string(); }

std::vector<IAssetAccessor::THeader> parseHeaders(const char* text) {
    std::vector<IAssetAccessor::THeader> out;
    if (!text) {
        return out;
    }
    std::istringstream in(text);
    std::string line;
    while (std::getline(in, line)) {
        auto colon = line.find(':');
        if (colon == std::string::npos) {
            continue;
        }
        auto trim = [](std::string s) {
            s.erase(0, s.find_first_not_of(" \t\r"));
            s.erase(s.find_last_not_of(" \t\r") + 1);
            return s;
        };
        out.emplace_back(trim(line.substr(0, colon)), trim(line.substr(colon + 1)));
    }
    return out;
}

// Fixed worker pool for Cesium's background tasks.
class WorkerPool final : public ITaskProcessor {
public:
    explicit WorkerPool(int threads) {
        for (int i = 0; i < threads; ++i) {
            workers_.emplace_back([this] { run(); });
        }
    }
    ~WorkerPool() override {
        {
            std::lock_guard lock(mutex_);
            stopping_ = true;
        }
        cv_.notify_all();
        for (auto& t : workers_) {
            t.join();
        }
    }
    void startTask(std::function<void()> f) override {
        {
            std::lock_guard lock(mutex_);
            queue_.push_back(std::move(f));
        }
        cv_.notify_one();
    }

private:
    void run() {
        for (;;) {
            std::function<void()> task;
            {
                std::unique_lock lock(mutex_);
                cv_.wait(lock, [this] { return stopping_ || !queue_.empty(); });
                if (stopping_ && queue_.empty()) {
                    return;
                }
                task = std::move(queue_.front());
                queue_.pop_front();
            }
            task();
        }
    }
    std::mutex mutex_;
    std::condition_variable cv_;
    std::deque<std::function<void()>> queue_;
    std::vector<std::thread> workers_;
    bool stopping_ = false;
};

// CPU copy of one primitive, kept until Java uploads it.
struct PrimitiveData {
    double model[16]{};
    std::vector<float> positions;
    std::vector<float> normals;
    std::vector<float> overlayUv[4];
    std::vector<float> baseUv;
    std::vector<uint32_t> indices;
    std::vector<uint8_t> basePixels;
    int32_t baseWidth = 0;
    int32_t baseHeight = 0;
    float baseColor[4]{1, 1, 1, 1};
};

struct MeshData {
    std::vector<PrimitiveData> primitives;
};

struct RasterData {
    std::vector<uint8_t> rgba;
    int32_t width = 0;
    int32_t height = 0;
};

struct TileRes {
    int64_t id;
};

struct RasterRes {
    int64_t id;
};

// Event plus the data its pointers refer to.
struct PendingEvent {
    sa_event ev{};
    std::unique_ptr<MeshData> mesh;
    std::unique_ptr<RasterData> raster;
    std::vector<sa_primitive> prims;
};

std::vector<uint8_t> toRgba8(const CesiumImage::ImageAsset& img) {
    std::vector<uint8_t> out;
    if (img.compressedPixelFormat != CesiumImage::GpuCompressedPixelFormat::NONE || img.bytesPerChannel != 1 ||
        img.width <= 0 || img.height <= 0 || img.channels < 1 || img.channels > 4) {
        return out;
    }
    const size_t pixels = size_t(img.width) * size_t(img.height);
    if (img.pixelData.size() < pixels * size_t(img.channels)) {
        return out;
    }
    out.resize(pixels * 4);
    const auto* src = reinterpret_cast<const uint8_t*>(img.pixelData.data());
    for (size_t i = 0; i < pixels; ++i) {
        const uint8_t* s = src + i * size_t(img.channels);
        uint8_t* d = out.data() + i * 4;
        switch (img.channels) {
        case 1: d[0] = d[1] = d[2] = s[0]; d[3] = 255; break;
        case 2: d[0] = d[1] = d[2] = s[0]; d[3] = s[1]; break;
        case 3: d[0] = s[0]; d[1] = s[1]; d[2] = s[2]; d[3] = 255; break;
        default: std::memcpy(d, s, 4); break;
        }
    }
    return out;
}

// Overlay uvs are always float vec2.
void readOverlayUv(const CesiumGltf::Model& model, int32_t accessorIndex, int64_t count, std::vector<float>& out) {
    CesiumGltf::AccessorView<glm::vec2> view(model, accessorIndex);
    if (view.status() != CesiumGltf::AccessorViewStatus::Valid || view.size() != count) {
        return;
    }
    out.resize(size_t(count) * 2);
    for (int64_t i = 0; i < count; ++i) {
        out[size_t(i) * 2] = view[i].x;
        out[size_t(i) * 2 + 1] = view[i].y;
    }
}

// TEXCOORD_n may be float or normalized integers.
void readTexCoord(const CesiumGltf::Model& model, const CesiumGltf::MeshPrimitive& prim, int32_t set, int64_t count,
    std::vector<float>& out) {
    auto view = CesiumGltf::getTexCoordAccessorView(model, prim, set);
    out.resize(size_t(count) * 2);
    for (int64_t i = 0; i < count; ++i) {
        auto uv = std::visit(CesiumGltf::TexCoordFromAccessor{i}, view);
        if (!uv) {
            out.clear();
            return;
        }
        out[size_t(i) * 2] = float(uv->x);
        out[size_t(i) * 2 + 1] = float(uv->y);
    }
}

// Takes the up axis from the load result.
std::unique_ptr<MeshData> extractMesh(CesiumGltf::Model& model, const glm::dmat4& tileTransform,
    CesiumGeometry::Axis upAxis) {
    auto mesh = std::make_unique<MeshData>();
    glm::dmat4 root = CesiumGltfContent::GltfUtilities::applyRtcCenter(model, tileTransform);
    root = root * CesiumGeometry::Transforms::getUpAxisTransform(upAxis, CesiumGeometry::Axis::Z);

    model.forEachPrimitiveInScene(-1, [&](CesiumGltf::Model& gltf, CesiumGltf::Node&, CesiumGltf::Mesh&,
                                          CesiumGltf::MeshPrimitive& prim, const glm::dmat4& nodeTransform) {
        if (prim.mode != CesiumGltf::MeshPrimitive::Mode::TRIANGLES) {
            return;
        }
        auto posIt = prim.attributes.find("POSITION");
        if (posIt == prim.attributes.end()) {
            return;
        }
        CesiumGltf::AccessorView<glm::vec3> positions(gltf, posIt->second);
        if (positions.status() != CesiumGltf::AccessorViewStatus::Valid || positions.size() == 0) {
            return;
        }
        PrimitiveData p;
        const glm::dmat4 m = root * nodeTransform;
        std::memcpy(p.model, &m[0][0], sizeof(p.model));
        const int64_t n = positions.size();
        p.positions.resize(size_t(n) * 3);
        for (int64_t i = 0; i < n; ++i) {
            const glm::vec3& v = positions[i];
            p.positions[size_t(i) * 3] = v.x;
            p.positions[size_t(i) * 3 + 1] = v.y;
            p.positions[size_t(i) * 3 + 2] = v.z;
        }

        auto nIt = prim.attributes.find("NORMAL");
        if (nIt != prim.attributes.end()) {
            CesiumGltf::AccessorView<glm::vec3> normals(gltf, nIt->second);
            if (normals.status() == CesiumGltf::AccessorViewStatus::Valid && normals.size() == n) {
                p.normals.resize(size_t(n) * 3);
                for (int64_t i = 0; i < n; ++i) {
                    p.normals[size_t(i) * 3] = normals[i].x;
                    p.normals[size_t(i) * 3 + 1] = normals[i].y;
                    p.normals[size_t(i) * 3 + 2] = normals[i].z;
                }
            }
        }

        for (int slot = 0; slot < 4; ++slot) {
            auto it = prim.attributes.find("_CESIUMOVERLAY_" + std::to_string(slot));
            if (it != prim.attributes.end()) {
                readOverlayUv(gltf, it->second, n, p.overlayUv[slot]);
            }
        }

        // Indices, or a plain list when there are none.
        if (prim.indices >= 0) {
            auto idx = CesiumGltf::getIndexAccessorView(gltf, prim);
            const int64_t count = std::visit(CesiumGltf::CountFromAccessor{}, idx);
            p.indices.reserve(size_t(count));
            for (int64_t f = 0; f < count / 3; ++f) {
                auto tri = std::visit(CesiumGltf::IndicesForFaceFromAccessor{f, n, prim.mode}, idx);
                for (int64_t v : tri) {
                    if (v < 0 || v >= n) {
                        return;
                    }
                    p.indices.push_back(uint32_t(v));
                }
            }
        } else {
            p.indices.resize(size_t(n));
            for (int64_t i = 0; i < n; ++i) {
                p.indices[size_t(i)] = uint32_t(i);
            }
        }

        const auto* material = CesiumGltf::Model::getSafe(&gltf.materials, prim.material);
        if (material && material->pbrMetallicRoughness) {
            const auto& pbr = *material->pbrMetallicRoughness;
            for (int c = 0; c < 4 && c < int(pbr.baseColorFactor.size()); ++c) {
                p.baseColor[c] = float(pbr.baseColorFactor[size_t(c)]);
            }
            if (pbr.baseColorTexture) {
                const auto* tex = CesiumGltf::Model::getSafe(&gltf.textures, pbr.baseColorTexture->index);
                const auto* img = tex ? CesiumGltf::Model::getSafe(&gltf.images, tex->source) : nullptr;
                if (img && img->pAsset) {
                    p.basePixels = toRgba8(*img->pAsset);
                    if (!p.basePixels.empty()) {
                        p.baseWidth = img->pAsset->width;
                        p.baseHeight = img->pAsset->height;
                        readTexCoord(gltf, prim, int32_t(pbr.baseColorTexture->texCoord), n, p.baseUv);
                        if (p.baseUv.empty()) {
                            p.basePixels.clear();
                            p.baseWidth = p.baseHeight = 0;
                        }
                    }
                }
            }
        }
        mesh->primitives.push_back(std::move(p));
    });
    return mesh;
}

} // namespace

// Request counts for this session, split into cache and network.
struct NetStats {
    std::atomic<int64_t> requests{0};
    std::atomic<int64_t> network{0};
    std::atomic<int64_t> networkBytes{0};
};

struct sa_runtime;

class Resources final : public IPrepareRendererResources {
public:
    explicit Resources(sa_runtime* rt) : rt_(rt) {}

    Future<TileLoadResultAndRenderResources> prepareInLoadThread(const AsyncSystem& asyncSystem,
        TileLoadResult&& result, const glm::dmat4& transform, const std::any&) override {
        void* data = nullptr;
        if (auto* model = std::get_if<CesiumGltf::Model>(&result.contentKind)) {
            data = extractMesh(*model, transform, result.glTFUpAxis).release();
        }
        return asyncSystem.createResolvedFuture(TileLoadResultAndRenderResources{std::move(result), data});
    }

    void* prepareInMainThread(Tile&, void* loadResult) override;
    void free(Tile&, void* loadResult, void* mainResult) noexcept override;
    void* prepareRasterInLoadThread(CesiumImage::ImageAsset& image, const std::any&) override {
        auto r = std::make_unique<RasterData>();
        r->rgba = toRgba8(image);
        r->width = image.width;
        r->height = image.height;
        return r->rgba.empty() ? nullptr : r.release();
    }
    void* prepareRasterInMainThread(RasterOverlayTile& rasterTile, void* loadResult) override;
    void freeRaster(const RasterOverlayTile&, void* loadResult, void* mainResult) noexcept override;
    void attachRasterInMainThread(const Tile& tile, int32_t slot, const RasterOverlayTile& rasterTile,
        void* mainResources, const glm::dvec2& translation, const glm::dvec2& scale) override;
    void detachRasterInMainThread(const Tile& tile, int32_t slot, const RasterOverlayTile& rasterTile,
        void* mainResources) noexcept override;

private:
    sa_runtime* rt_;
};

struct sa_runtime {
    std::shared_ptr<WorkerPool> pool;
    std::shared_ptr<NetStats> stats = std::make_shared<NetStats>();
    AsyncSystem asyncSystem;
    std::shared_ptr<IAssetAccessor> accessor;
    std::shared_ptr<CesiumUtility::CreditSystem> credits;
    std::shared_ptr<Resources> resources;
    std::shared_ptr<spdlog::logger> logger;

    std::mutex mutex;
    std::deque<PendingEvent> events;
    PendingEvent current;
    std::deque<std::string> loadErrors;
    std::map<const RasterOverlay*, int32_t> overlayIds;
    std::atomic<int64_t> nextId{1};
    std::vector<SharedFuture<void>> dying;

    sa_runtime(std::shared_ptr<WorkerPool> p) : pool(p), asyncSystem(p) {}

    void push(PendingEvent&& e) {
        std::lock_guard lock(mutex);
        events.push_back(std::move(e));
    }
    void loadError(std::string msg) {
        std::lock_guard lock(mutex);
        if (loadErrors.size() < 256) {
            loadErrors.push_back(std::move(msg));
        }
    }
    int32_t overlayIdOf(const RasterOverlay* o) {
        std::lock_guard lock(mutex);
        auto it = overlayIds.find(o);
        return it == overlayIds.end() ? -1 : it->second;
    }
};

void* Resources::prepareInMainThread(Tile&, void* loadResult) {
    auto res = new TileRes{rt_->nextId++};
    PendingEvent e;
    e.ev.kind = SA_EVENT_TILE_READY;
    e.ev.tile = res->id;
    e.mesh.reset(static_cast<MeshData*>(loadResult));
    if (e.mesh) {
        e.prims.reserve(e.mesh->primitives.size());
        for (auto& p : e.mesh->primitives) {
            sa_primitive s{};
            std::memcpy(s.model, p.model, sizeof(s.model));
            s.positions = p.positions.data();
            s.normals = p.normals.empty() ? nullptr : p.normals.data();
            for (int i = 0; i < 4; ++i) {
                s.overlay_uv[i] = p.overlayUv[i].empty() ? nullptr : p.overlayUv[i].data();
            }
            s.base_uv = p.baseUv.empty() ? nullptr : p.baseUv.data();
            s.indices = p.indices.data();
            s.base_pixels = p.basePixels.empty() ? nullptr : p.basePixels.data();
            std::memcpy(s.base_color, p.baseColor, sizeof(s.base_color));
            s.vertex_count = int32_t(p.positions.size() / 3);
            s.index_count = int32_t(p.indices.size());
            s.base_width = p.baseWidth;
            s.base_height = p.baseHeight;
            e.prims.push_back(s);
        }
    }
    e.ev.primitive_count = int32_t(e.prims.size());
    e.ev.primitives = e.prims.empty() ? nullptr : e.prims.data();
    rt_->push(std::move(e));
    return res;
}

void Resources::free(Tile&, void* loadResult, void* mainResult) noexcept {
    delete static_cast<MeshData*>(loadResult);
    if (auto* res = static_cast<TileRes*>(mainResult)) {
        PendingEvent e;
        e.ev.kind = SA_EVENT_TILE_FREE;
        e.ev.tile = res->id;
        rt_->push(std::move(e));
        delete res;
    }
}

void* Resources::prepareRasterInMainThread(RasterOverlayTile& rasterTile, void* loadResult) {
    std::unique_ptr<RasterData> data(static_cast<RasterData*>(loadResult));
    if (!data) {
        return nullptr;
    }
    auto res = new RasterRes{rt_->nextId++};
    PendingEvent e;
    e.ev.kind = SA_EVENT_RASTER_READY;
    e.ev.raster = res->id;
    e.ev.overlay_id = rt_->overlayIdOf(&rasterTile.getOverlay());
    e.ev.width = data->width;
    e.ev.height = data->height;
    e.ev.pixels = data->rgba.data();
    e.raster = std::move(data);
    rt_->push(std::move(e));
    return res;
}

void Resources::freeRaster(const RasterOverlayTile&, void* loadResult, void* mainResult) noexcept {
    delete static_cast<RasterData*>(loadResult);
    if (auto* res = static_cast<RasterRes*>(mainResult)) {
        PendingEvent e;
        e.ev.kind = SA_EVENT_RASTER_FREE;
        e.ev.raster = res->id;
        rt_->push(std::move(e));
        delete res;
    }
}

// Tile resources come from the tile content, not the raster.
static TileRes* tileResources(const Tile& tile) {
    const auto* content = tile.getContent().getRenderContent();
    return content ? static_cast<TileRes*>(content->getRenderResources()) : nullptr;
}

void Resources::attachRasterInMainThread(const Tile& t, int32_t slot, const RasterOverlayTile& rasterTile,
    void* rasterResources, const glm::dvec2& translation, const glm::dvec2& scale) {
    auto* tile = tileResources(t);
    auto* raster = static_cast<RasterRes*>(rasterResources ? rasterResources : rasterTile.getRendererResources());
    if (!tile || !raster) {
        return;
    }
    PendingEvent e;
    e.ev.kind = SA_EVENT_RASTER_ATTACH;
    e.ev.tile = tile->id;
    e.ev.raster = raster->id;
    e.ev.overlay_slot = slot;
    e.ev.overlay_id = rt_->overlayIdOf(&rasterTile.getOverlay());
    e.ev.translation[0] = translation.x;
    e.ev.translation[1] = translation.y;
    e.ev.scale[0] = scale.x;
    e.ev.scale[1] = scale.y;
    rt_->push(std::move(e));
}

void Resources::detachRasterInMainThread(const Tile& t, int32_t slot, const RasterOverlayTile& rasterTile,
    void* rasterResources) noexcept {
    auto* tile = tileResources(t);
    auto* raster = static_cast<RasterRes*>(rasterResources ? rasterResources : rasterTile.getRendererResources());
    if (!tile) {
        return;
    }
    PendingEvent e;
    e.ev.kind = SA_EVENT_RASTER_DETACH;
    e.ev.tile = tile->id;
    e.ev.raster = raster ? raster->id : 0;
    e.ev.overlay_slot = slot;
    rt_->push(std::move(e));
}

struct sa_tileset {
    sa_runtime* rt;
    std::unique_ptr<Tileset> tileset;
    std::map<int32_t, IntrusivePointer<RasterOverlay>> overlays;
    int32_t views = 0;
};

// Tiles a tileset may load at once, more than Cesium's default since terrain comes from our own local server.
constexpr uint32_t TILE_LOADS = 40;

struct sa_view {
    sa_tileset* ts = nullptr;
    TilesetViewGroup group;
    std::vector<int64_t> tiles;
    int32_t pending = 0;
};

extern "C" {

SA_API int32_t sa_abi_version(void) { return SA_ABI_VERSION; }
SA_API int32_t sa_sizeof_event(void) { return int32_t(sizeof(sa_event)); }
SA_API int32_t sa_sizeof_primitive(void) { return int32_t(sizeof(sa_primitive)); }
SA_API int32_t sa_sizeof_overlay_desc(void) { return int32_t(sizeof(sa_overlay_desc)); }

SA_API int32_t sa_last_error(char* buf, int32_t cap) {
    if (buf && cap > 0) {
        size_t n = std::min(size_t(cap - 1), g_lastError.size());
        std::memcpy(buf, g_lastError.data(), n);
        buf[n] = '\0';
    }
    return int32_t(g_lastError.size());
}

namespace {
// Finds the system CA bundle for HTTPS tile requests.
std::string systemCaBundle() {
    if (const char* env = std::getenv("SSL_CERT_FILE"); env && *env && std::filesystem::exists(env)) {
        return env;
    }
    for (const char* path : {"/etc/ssl/certs/ca-certificates.crt", "/etc/pki/tls/certs/ca-bundle.crt",
                             "/etc/ssl/ca-bundle.pem", "/etc/pki/ca-trust/extracted/pem/tls-ca-bundle.pem",
                             "/etc/ssl/cert.pem"}) {
        if (std::filesystem::exists(path)) {
            return path;
        }
    }
    return {};
}

// Response wrapper with replaced headers.
class OverriddenResponse final : public IAssetResponse {
public:
    OverriddenResponse(const IAssetResponse* inner, HttpHeaders headers) : inner_(inner), headers_(std::move(headers)) {}
    uint16_t statusCode() const noexcept override { return inner_->statusCode(); }
    std::string contentType() const override { return inner_->contentType(); }
    const HttpHeaders& headers() const noexcept override { return headers_; }
    std::span<const std::byte> data() const noexcept override { return inner_->data(); }

private:
    const IAssetResponse* inner_;
    HttpHeaders headers_;
};

// Request wrapper that carries an OverriddenResponse.
class HeaderOverride final : public IAssetRequest {
public:
    HeaderOverride(std::shared_ptr<IAssetRequest> inner, HttpHeaders headers)
        : inner_(std::move(inner)), response_(inner_->response(), std::move(headers)) {}
    const std::string& method() const noexcept override { return inner_->method(); }
    const std::string& url() const noexcept override { return inner_->url(); }
    const HttpHeaders& headers() const noexcept override { return inner_->headers(); }
    const IAssetResponse* response() const noexcept override { return &response_; }

private:
    std::shared_ptr<IAssetRequest> inner_;
    OverriddenResponse response_;
};

// Response that says the tile does not exist.
class NotFoundResponse final : public IAssetResponse {
public:
    uint16_t statusCode() const noexcept override { return 404; }
    std::string contentType() const override { return "text/plain"; }
    const HttpHeaders& headers() const noexcept override { return headers_; }
    std::span<const std::byte> data() const noexcept override { return {}; }

private:
    HttpHeaders headers_;
};

// Request wrapper that carries a NotFoundResponse in place of the server's answer.
class NotFoundRequest final : public IAssetRequest {
public:
    explicit NotFoundRequest(std::shared_ptr<IAssetRequest> inner) : inner_(std::move(inner)) {}
    const std::string& method() const noexcept override { return inner_->method(); }
    const std::string& url() const noexcept override { return inner_->url(); }
    const HttpHeaders& headers() const noexcept override { return inner_->headers(); }
    const IAssetResponse* response() const noexcept override { return &response_; }

private:
    std::shared_ptr<IAssetRequest> inner_;
    NotFoundResponse response_;
};

// Answers not found for "no imagery here" placeholder tiles, so the globe draws the coarser tile above instead.
class MissingTileAccessor final : public IAssetAccessor {
public:
    explicit MissingTileAccessor(std::shared_ptr<IAssetAccessor> inner) : inner_(std::move(inner)) {}

    Future<std::shared_ptr<IAssetRequest>> get(const AsyncSystem& async, const std::string& url,
        const std::vector<THeader>& headers) override {
        return inner_->get(async, askForNotFound(url), headers).thenImmediately(screen);
    }

    Future<std::shared_ptr<IAssetRequest>> request(const AsyncSystem& async, const std::string& verb,
        const std::string& url, const std::vector<THeader>& headers, const std::span<const std::byte>& body) override {
        return inner_->request(async, verb, url, headers, body);
    }

    void tick() noexcept override { inner_->tick(); }

    // ArcGIS tile services send a "Map data not yet available" picture unless asked to answer not found.
    static std::string askForNotFound(const std::string& url) {
        bool arcgis = url.find("/MapServer/tile/") != std::string::npos
            || url.find("/ImageServer/tile/") != std::string::npos;
        if (!arcgis || url.find("blankTile=") != std::string::npos) {
            return url;
        }
        return url + (url.find('?') == std::string::npos ? "?" : "&") + "blankTile=false";
    }

private:
    // Size and FNV-1a hash of Esri's 256 pixel "Map data not yet available" tile.
    static constexpr size_t ESRI_PLACEHOLDER_SIZE = 2521;
    static constexpr uint64_t ESRI_PLACEHOLDER_HASH = 0x484ab5da02f7864fULL;

    static uint64_t fnv1a(std::span<const std::byte> data) {
        uint64_t h = 0xcbf29ce484222325ULL;
        for (std::byte b : data) {
            h = (h ^ uint64_t(b)) * 0x100000001b3ULL;
        }
        return h;
    }

    static std::shared_ptr<IAssetRequest> screen(std::shared_ptr<IAssetRequest>&& req) {
        const IAssetResponse* res = req->response();
        if (!res || res->statusCode() != 200) {
            return std::move(req);
        }
        const HttpHeaders& h = res->headers();
        auto info = h.find("X-VE-Tile-Info");
        bool bingEmpty = info != h.end() && info->second == "no-tile";
        std::span<const std::byte> data = res->data();
        bool esriEmpty = data.size() == ESRI_PLACEHOLDER_SIZE && fnv1a(data) == ESRI_PLACEHOLDER_HASH;
        if (bingEmpty || esriEmpty) {
            return std::make_shared<NotFoundRequest>(std::move(req));
        }
        return std::move(req);
    }

    std::shared_ptr<IAssetAccessor> inner_;
};

// Keeps image and terrain tiles fresh in the cache for at least 30 days.
class FreshTilesAccessor final : public IAssetAccessor {
public:
    explicit FreshTilesAccessor(std::shared_ptr<IAssetAccessor> inner) : inner_(std::move(inner)) {}

    Future<std::shared_ptr<IAssetRequest>> get(const AsyncSystem& async, const std::string& url,
        const std::vector<THeader>& headers) override {
        return inner_->get(async, url, headers).thenImmediately(fresh);
    }

    Future<std::shared_ptr<IAssetRequest>> request(const AsyncSystem& async, const std::string& verb,
        const std::string& url, const std::vector<THeader>& headers, const std::span<const std::byte>& body) override {
        return inner_->request(async, verb, url, headers, body);
    }

    void tick() noexcept override { inner_->tick(); }

private:
    static constexpr long MIN_AGE = 30L * 24 * 3600;

    static std::shared_ptr<IAssetRequest> fresh(std::shared_ptr<IAssetRequest>&& req) {
        const IAssetResponse* res = req->response();
        if (!res || res->statusCode() != 200) {
            return std::move(req);
        }
        std::string type = res->contentType();
        bool tile = type.rfind("image/", 0) == 0 || type.find("quantized-mesh") != std::string::npos;
        if (!tile) {
            return std::move(req);
        }
        HttpHeaders h = res->headers();
        auto cc = h.find("Cache-Control");
        std::string control = cc == h.end() ? std::string() : cc->second;
        if (control.find("no-store") != std::string::npos) {
            return std::move(req);
        }
        long age = 0;
        if (auto at = control.find("max-age="); at != std::string::npos) {
            age = std::strtol(control.c_str() + at + 8, nullptr, 10);
        }
        if (age >= MIN_AGE) {
            return std::move(req);
        }
        h["Cache-Control"] = "max-age=" + std::to_string(MIN_AGE);
        h.erase("Expires");
        return std::make_shared<HeaderOverride>(std::move(req), std::move(h));
    }

    std::shared_ptr<IAssetAccessor> inner_;
};

// Sends loopback requests around the disk cache, since the local terrain server builds them on demand.
class LoopbackBypass final : public IAssetAccessor {
public:
    LoopbackBypass(std::shared_ptr<IAssetAccessor> cached, std::shared_ptr<IAssetAccessor> direct)
        : cached_(std::move(cached)), direct_(std::move(direct)) {}

    Future<std::shared_ptr<IAssetRequest>> get(const AsyncSystem& async, const std::string& url,
        const std::vector<THeader>& headers) override {
        return (local(url) ? direct_ : cached_)->get(async, url, headers);
    }

    Future<std::shared_ptr<IAssetRequest>> request(const AsyncSystem& async, const std::string& verb,
        const std::string& url, const std::vector<THeader>& headers, const std::span<const std::byte>& body) override {
        return (local(url) ? direct_ : cached_)->request(async, verb, url, headers, body);
    }

    // The cached chain ends in the direct one, so one tick reaches both.
    void tick() noexcept override { cached_->tick(); }

private:
    static bool local(const std::string& url) { return url.rfind("http://127.0.0.1:", 0) == 0; }

    std::shared_ptr<IAssetAccessor> cached_;
    std::shared_ptr<IAssetAccessor> direct_;
};

// Counts the requests that pass through.
class CountingAccessor final : public IAssetAccessor {
public:
    CountingAccessor(std::shared_ptr<IAssetAccessor> inner, std::shared_ptr<NetStats> stats, bool network)
        : inner_(std::move(inner)), stats_(std::move(stats)), network_(network) {}

    Future<std::shared_ptr<IAssetRequest>> get(const AsyncSystem& async, const std::string& url,
        const std::vector<THeader>& headers) override {
        if (!network_) {
            stats_->requests++;
            return inner_->get(async, url, headers);
        }
        stats_->network++;
        return inner_->get(async, url, headers).thenImmediately(
            [stats = stats_](std::shared_ptr<IAssetRequest>&& req) {
                if (const IAssetResponse* res = req->response()) {
                    stats->networkBytes += int64_t(res->data().size());
                }
                return std::move(req);
            });
    }

    Future<std::shared_ptr<IAssetRequest>> request(const AsyncSystem& async, const std::string& verb,
        const std::string& url, const std::vector<THeader>& headers, const std::span<const std::byte>& body) override {
        return inner_->request(async, verb, url, headers, body);
    }

    void tick() noexcept override { inner_->tick(); }

private:
    std::shared_ptr<IAssetAccessor> inner_;
    std::shared_ptr<NetStats> stats_;
    bool network_;
};
} // namespace

SA_API sa_runtime* sa_runtime_create(const char* cachePath, const char* userAgent, int32_t workerThreads) {
    try {
        static std::once_flag once;
        std::call_once(once, [] { Cesium3DTilesContent::registerAllTileContentTypes(); });

        int threads = workerThreads > 0 ? workerThreads
                                        : std::max(2, int(std::thread::hardware_concurrency()) - 1);
        auto rt = std::make_unique<sa_runtime>(std::make_shared<WorkerPool>(threads));
        rt->logger = spdlog::default_logger();
        CesiumCurl::CurlAssetAccessorOptions curlOptions;
        if (userAgent && *userAgent) {
            curlOptions.userAgent = userAgent;
        }
        // Use this system's CA bundle rather than the build machine's.
        curlOptions.certificateFile = systemCaBundle();
        std::shared_ptr<IAssetAccessor> accessor = std::make_shared<CesiumCurl::CurlAssetAccessor>(curlOptions);
        accessor = std::make_shared<CountingAccessor>(accessor, rt->stats, true);
        accessor = std::make_shared<GunzipAssetAccessor>(accessor);
        accessor = std::make_shared<MissingTileAccessor>(accessor);
        if (cachePath && *cachePath) {
            std::shared_ptr<IAssetAccessor> direct = accessor;
            accessor = std::make_shared<FreshTilesAccessor>(accessor);
            // Holds about two to four gigabytes of tiles.
            auto cache = std::make_shared<SqliteCache>(rt->logger, std::string(cachePath), 65536);
            accessor = std::make_shared<CachingAssetAccessor>(rt->logger, accessor, cache);
            accessor = std::make_shared<LoopbackBypass>(accessor, direct);
        }
        rt->accessor = std::make_shared<CountingAccessor>(accessor, rt->stats, false);
        rt->credits = std::make_shared<CesiumUtility::CreditSystem>();
        rt->resources = std::make_shared<Resources>(rt.get());
        return rt.release();
    } catch (const std::exception& ex) {
        setError(std::string("runtime: ") + ex.what());
        return nullptr;
    }
}

SA_API void sa_runtime_stats(sa_runtime* rt, int64_t* out) {
    out[0] = rt->stats->requests.load();
    out[1] = rt->stats->network.load();
    out[2] = rt->stats->networkBytes.load();
}

SA_API void sa_runtime_destroy(sa_runtime* rt) {
    if (!rt) {
        return;
    }
    // Pump until each tileset finishes tearing down.
    for (auto& done : rt->dying) {
        while (!done.isReady()) {
            rt->asyncSystem.dispatchMainThreadTasks();
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    }
    rt->dying.clear();
    rt->asyncSystem.dispatchMainThreadTasks();
    delete rt;
}

SA_API void sa_runtime_tick(sa_runtime* rt) {
    rt->asyncSystem.dispatchMainThreadTasks();
    std::erase_if(rt->dying, [](const SharedFuture<void>& done) { return done.isReady(); });
}

SA_API int32_t sa_next_event(sa_runtime* rt, sa_event* out) {
    std::lock_guard lock(rt->mutex);
    rt->current = PendingEvent{};
    if (rt->events.empty()) {
        return 0;
    }
    rt->current = std::move(rt->events.front());
    rt->events.pop_front();
    // Moved vectors keep their buffers, so pointers stay valid.
    if (!rt->current.prims.empty()) {
        rt->current.ev.primitives = rt->current.prims.data();
    }
    *out = rt->current.ev;
    return 1;
}

SA_API int32_t sa_next_load_error(sa_runtime* rt, char* buf, int32_t cap) {
    std::lock_guard lock(rt->mutex);
    if (rt->loadErrors.empty()) {
        return 0;
    }
    std::string msg = std::move(rt->loadErrors.front());
    rt->loadErrors.pop_front();
    if (buf && cap > 0) {
        size_t n = std::min(size_t(cap - 1), msg.size());
        std::memcpy(buf, msg.data(), n);
        buf[n] = '\0';
    }
    return int32_t(std::max<size_t>(msg.size(), 1));
}

SA_API sa_tileset* sa_tileset_create(sa_runtime* rt, int32_t kind, const char* url, int64_t ionAssetId,
    const char* token, const char* headers) {
    try {
        TilesetExternals externals{rt->accessor, rt->resources, rt->asyncSystem, rt->credits, rt->logger};
        TilesetOptions options;
        options.enableOcclusionCulling = false;
        // Neighbors of tiles on screen load too, so panning finds the ground past the edges ready.
        options.preloadSiblings = true;
        options.maximumSimultaneousTileLoads = TILE_LOADS;
        options.requestHeaders = parseHeaders(headers);
        options.loadErrorCallback = [rt](const TilesetLoadFailureDetails& d) { rt->loadError("tileset: " + d.message); };
        auto ts = std::make_unique<sa_tileset>();
        ts->rt = rt;
        switch (kind) {
        case SA_TILESET_ELLIPSOID:
            ts->tileset = EllipsoidTilesetLoader::createTileset(externals, options);
            break;
        case SA_TILESET_URL:
            ts->tileset = std::make_unique<Tileset>(externals, str(url), options);
            break;
        case SA_TILESET_ION:
            ts->tileset = std::make_unique<Tileset>(externals, ionAssetId, str(token), options);
            break;
        default:
            setError("unknown tileset kind " + std::to_string(kind));
            return nullptr;
        }
        return ts.release();
    } catch (const std::exception& ex) {
        setError(std::string("tileset: ") + ex.what());
        return nullptr;
    }
}

SA_API void sa_tileset_destroy(sa_tileset* ts) {
    if (!ts) {
        return;
    }
    if (ts->views > 0) {
        setError("tileset destroyed while views still use it");
    }
    ts->rt->dying.push_back(ts->tileset->getAsyncDestructionCompleteEvent());
    ts->tileset.reset();
    delete ts;
}

SA_API int32_t sa_tileset_add_overlay(sa_tileset* ts, const sa_overlay_desc* d) {
    try {
        sa_runtime* rt = ts->rt;
        RasterOverlayOptions ro;
        if (d->sse_tenths > 0) {
            ro.maximumScreenSpaceError = d->sse_tenths / 10.0;
        }
        std::string name = str(d->name);
        ro.loadErrorCallback = [rt, name](const RasterOverlayLoadFailureDetails& f) {
            rt->loadError("overlay " + name + ": " + f.message);
        };
        auto headers = parseHeaders(d->headers);
        const uint32_t tile = d->tile_size > 0 ? uint32_t(d->tile_size) : 256u;
        const bool geo = d->geographic != 0;
        IntrusivePointer<RasterOverlay> overlay;
        switch (d->kind) {
        case SA_OVERLAY_URL_TEMPLATE: {
            UrlTemplateRasterOverlayOptions o;
            if (d->credit) o.credit = d->credit;
            o.minimumLevel = uint32_t(std::max(0, d->min_level));
            if (d->max_level > 0) o.maximumLevel = uint32_t(d->max_level);
            o.tileWidth = o.tileHeight = tile;
            if (geo) {
                o.projection = CesiumGeospatial::GeographicProjection();
                o.tilingScheme = CesiumGeometry::QuadtreeTilingScheme(
                    CesiumGeospatial::GeographicProjection::computeMaximumProjectedRectangle(), 2, 1);
            }
            overlay = new UrlTemplateRasterOverlay(name, str(d->url), headers, o, ro);
            break;
        }
        case SA_OVERLAY_WMS: {
            WebMapServiceRasterOverlayOptions o;
            o.layers = str(d->layer);
            if (d->format) o.format = d->format;
            if (d->credit) o.credit = d->credit;
            o.minimumLevel = std::max(0, d->min_level);
            if (d->max_level > 0) o.maximumLevel = d->max_level;
            o.tileWidth = o.tileHeight = int32_t(tile);
            overlay = new WebMapServiceRasterOverlay(name, str(d->url), headers, o, ro);
            break;
        }
        case SA_OVERLAY_WMTS: {
            WebMapTileServiceRasterOverlayOptions o;
            o.layer = str(d->layer);
            o.style = d->style ? d->style : "default";
            o.tileMatrixSetID = str(d->tile_matrix_set);
            if (d->format) o.format = d->format;
            if (d->credit) o.credit = d->credit;
            if (d->max_level > 0) o.maximumLevel = uint32_t(d->max_level);
            o.tileWidth = o.tileHeight = tile;
            if (geo) {
                o.projection = CesiumGeospatial::GeographicProjection();
                o.tilingScheme = CesiumGeometry::QuadtreeTilingScheme(
                    CesiumGeospatial::GeographicProjection::computeMaximumProjectedRectangle(), 2, 1);
            }
            overlay = new WebMapTileServiceRasterOverlay(name, str(d->url), headers, o, ro);
            break;
        }
        case SA_OVERLAY_TMS: {
            TileMapServiceRasterOverlayOptions o;
            if (d->format) o.fileExtension = d->format;
            if (d->credit) o.credit = d->credit;
            if (d->max_level > 0) o.maximumLevel = uint32_t(d->max_level);
            overlay = new TileMapServiceRasterOverlay(name, str(d->url), headers, o, ro);
            break;
        }
        case SA_OVERLAY_BING:
            overlay = new BingMapsRasterOverlay(name, d->url ? d->url : "https://dev.virtualearth.net", str(d->key),
                d->layer ? d->layer : BingMapsStyle::AERIAL, "", ro);
            break;
        case SA_OVERLAY_ION: {
            auto ion = new IonRasterOverlay(name, d->ion_asset_id, str(d->key), ro);
            // Asset options for ion's Google imagery.
            if (d->style && *d->style) {
                ion->setAssetOptions(std::string(d->style));
            }
            overlay = ion;
            break;
        }
        case SA_OVERLAY_AZURE: {
            AzureMapsSessionParameters p;
            p.key = str(d->key);
            if (d->layer) p.tilesetId = d->layer;
            overlay = new AzureMapsRasterOverlay(name, p, ro);
            break;
        }
        case SA_OVERLAY_GOOGLE_2D: {
            GoogleMapTilesNewSessionParameters p;
            p.key = str(d->key);
            if (d->layer) p.mapType = d->layer;
            if (d->style && *d->style) {
                std::vector<std::string> layers;
                std::istringstream in(d->style);
                std::string item;
                while (std::getline(in, item, ',')) {
                    if (!item.empty()) layers.push_back(item);
                }
                p.layerTypes = layers;
            }
            if (d->url && *d->url) p.apiBaseUrl = d->url;
            overlay = new GoogleMapTilesRasterOverlay(name, p, ro);
            break;
        }
        default:
            setError("unknown overlay kind " + std::to_string(d->kind));
            return -1;
        }
        int32_t id = int32_t(rt->nextId++);
        {
            std::lock_guard lock(rt->mutex);
            rt->overlayIds[overlay.get()] = id;
        }
        ts->overlays[id] = overlay;
        ts->tileset->getOverlays().add(overlay);
        return id;
    } catch (const std::exception& ex) {
        setError(std::string("overlay: ") + ex.what());
        return -1;
    }
}

SA_API int32_t sa_tileset_remove_overlay(sa_tileset* ts, int32_t id) {
    auto it = ts->overlays.find(id);
    if (it == ts->overlays.end()) {
        return 0;
    }
    ts->tileset->getOverlays().remove(it->second);
    {
        std::lock_guard lock(ts->rt->mutex);
        ts->rt->overlayIds.erase(it->second.get());
    }
    ts->overlays.erase(it);
    return 1;
}

SA_API void sa_tileset_load(sa_tileset* ts) { ts->tileset->loadTiles(); }

SA_API float sa_tileset_progress(sa_tileset* ts) { return ts->tileset->computeLoadProgress(); }

SA_API sa_view* sa_view_create(sa_tileset* ts) {
    auto v = new sa_view{ts, TilesetViewGroup(), {}, 0};
    ts->views++;
    return v;
}

SA_API void sa_view_destroy(sa_view* view) {
    if (!view) {
        return;
    }
    view->ts->views--;
    delete view;
}

SA_API int32_t sa_view_update(sa_view* view, const double* c, float dt) {
    try {
        ViewState state(glm::dvec3(c[0], c[1], c[2]), glm::dvec3(c[3], c[4], c[5]), glm::dvec3(c[6], c[7], c[8]),
            glm::dvec2(c[9], c[10]), c[11], c[12]);
        const ViewUpdateResult& r = view->ts->tileset->updateViewGroup(view->group, {state}, dt);
        view->tiles.clear();
        for (const auto& tile : r.tilesToRenderThisFrame) {
            const auto* content = tile->getContent().getRenderContent();
            if (!content) {
                continue;
            }
            if (auto* res = static_cast<TileRes*>(content->getRenderResources())) {
                view->tiles.push_back(res->id);
            }
        }
        view->pending = r.workerThreadTileLoadQueueLength + r.mainThreadTileLoadQueueLength;
        // Tiles already downloading and imagery not yet attached count as pending too.
        if (view->pending == 0 && view->group.getPreviousLoadProgressPercentage() < 100.0f) {
            view->pending = 1;
        }
        return int32_t(view->tiles.size());
    } catch (const std::exception& ex) {
        setError(std::string("update: ") + ex.what());
        return -1;
    }
}

SA_API int32_t sa_view_tiles(sa_view* view, int64_t* out, int32_t cap) {
    int32_t n = std::min<int32_t>(cap, int32_t(view->tiles.size()));
    std::copy_n(view->tiles.begin(), n, out);
    return n;
}

SA_API int32_t sa_view_pending(sa_view* view) { return view->pending; }

} // extern "C"
