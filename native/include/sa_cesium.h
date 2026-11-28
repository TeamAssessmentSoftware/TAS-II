// C API over Cesium Native for the Java engine. All calls on one thread unless noted.
#ifndef SA_CESIUM_H
#define SA_CESIUM_H

#include <stdint.h>

#if defined(_WIN32)
#define SA_API __declspec(dllexport)
#else
#define SA_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

#define SA_ABI_VERSION 2

typedef struct sa_runtime sa_runtime;
typedef struct sa_tileset sa_tileset;
typedef struct sa_view sa_view;

enum {
    SA_EVENT_TILE_READY = 1,
    SA_EVENT_TILE_FREE = 2,
    SA_EVENT_RASTER_READY = 3,
    SA_EVENT_RASTER_FREE = 4,
    SA_EVENT_RASTER_ATTACH = 5,
    SA_EVENT_RASTER_DETACH = 6,
};

enum {
    SA_TILESET_ELLIPSOID = 0,
    SA_TILESET_URL = 1,
    SA_TILESET_ION = 2,
};

enum {
    SA_OVERLAY_URL_TEMPLATE = 1,
    SA_OVERLAY_WMS = 2,
    SA_OVERLAY_WMTS = 3,
    SA_OVERLAY_TMS = 4,
    SA_OVERLAY_BING = 5,
    SA_OVERLAY_ION = 6,
    SA_OVERLAY_GOOGLE_2D = 7,
    SA_OVERLAY_AZURE = 8,
};

// 8-byte fields first, so the layout has no padding on any 64-bit target
typedef struct sa_primitive {
    double model[16];            // column-major, primitive space to ECEF metres
    const float* positions;      // xyz per vertex
    const float* normals;        // xyz per vertex, or NULL
    const float* overlay_uv[4];  // uv per vertex for overlay slot 0..3, or NULL
    const float* base_uv;        // uv for the base colour texture, or NULL
    const uint32_t* indices;     // triangle list
    const uint8_t* base_pixels;  // RGBA8 base colour texture, or NULL
    float base_color[4];
    int32_t vertex_count;
    int32_t index_count;
    int32_t base_width;
    int32_t base_height;
} sa_primitive;

typedef struct sa_event {
    int64_t tile;
    int64_t raster;
    const sa_primitive* primitives;  // TILE_READY
    const uint8_t* pixels;           // RASTER_READY, RGBA8 rows top to bottom
    double translation[2];           // RASTER_ATTACH: uv * scale + translation
    double scale[2];
    int32_t kind;
    int32_t overlay_slot;            // RASTER_ATTACH / DETACH: which overlay uv set
    int32_t overlay_id;              // RASTER_READY: overlay the raster belongs to
    int32_t primitive_count;
    int32_t width;
    int32_t height;
} sa_event;

typedef struct sa_overlay_desc {
    const char* name;
    const char* url;
    const char* headers;          // "Name: value" lines, or NULL
    const char* key;              // Bing, Google or ion token
    const char* layer;            // WMS layers, WMTS layer, Bing style, Google map type, Azure tileset id
    const char* style;            // WMTS style, Google layer types (comma separated), ion asset options (JSON)
    const char* tile_matrix_set;  // WMTS
    const char* format;           // image MIME type or file extension
    const char* credit;
    int64_t ion_asset_id;
    int32_t kind;
    int32_t min_level;
    int32_t max_level;            // 0 means the loader's default
    int32_t tile_size;            // 0 means 256
    int32_t geographic;           // 1 for EPSG:4326 tiling, else Web Mercator
    int32_t reserved;
} sa_overlay_desc;

SA_API int32_t sa_abi_version(void);
SA_API int32_t sa_sizeof_event(void);
SA_API int32_t sa_sizeof_primitive(void);
SA_API int32_t sa_sizeof_overlay_desc(void);

// Copies the last error on this thread into buf; returns its full length.
SA_API int32_t sa_last_error(char* buf, int32_t cap);

SA_API sa_runtime* sa_runtime_create(const char* cache_db_path, const char* user_agent, int32_t worker_threads);
// Requests this session into out[3]: all of them, those that went to the network, and the network bytes.
SA_API void sa_runtime_stats(sa_runtime* rt, int64_t* out);
// Waits for pending tileset teardown, then frees everything. Tilesets and views must be destroyed first.
SA_API void sa_runtime_destroy(sa_runtime* rt);
// Runs Cesium's main-thread work. Call once a frame before updating views.
SA_API void sa_runtime_tick(sa_runtime* rt);
// Pops the oldest event into out. Pointers in it stay valid until the next call. Returns 0 when empty.
SA_API int32_t sa_next_event(sa_runtime* rt, sa_event* out);
// Pops the oldest load failure message; returns its length, 0 when none.
SA_API int32_t sa_next_load_error(sa_runtime* rt, char* buf, int32_t cap);

SA_API sa_tileset* sa_tileset_create(sa_runtime* rt, int32_t kind, const char* url, int64_t ion_asset_id,
    const char* token, const char* headers);
SA_API void sa_tileset_destroy(sa_tileset* ts);
SA_API int32_t sa_tileset_add_overlay(sa_tileset* ts, const sa_overlay_desc* desc);
SA_API int32_t sa_tileset_remove_overlay(sa_tileset* ts, int32_t overlay_id);
// Starts the loads every view of this tileset asked for. Call after updating its views.
SA_API void sa_tileset_load(sa_tileset* ts);
// 0..100
SA_API float sa_tileset_progress(sa_tileset* ts);

SA_API sa_view* sa_view_create(sa_tileset* ts);
SA_API void sa_view_destroy(sa_view* view);
// camera: position xyz, direction xyz, up xyz (ECEF), width, height, horizontal fov, vertical fov (radians).
// Returns the number of tiles to draw, or -1 on error.
SA_API int32_t sa_view_update(sa_view* view, const double* camera, float delta_seconds);
// Tile ids to draw this frame, in no particular order. Returns how many were written.
SA_API int32_t sa_view_tiles(sa_view* view, int64_t* out, int32_t cap);
// Tiles still waiting to load for this view.
SA_API int32_t sa_view_pending(sa_view* view);

#ifdef __cplusplus
}
#endif

#endif
