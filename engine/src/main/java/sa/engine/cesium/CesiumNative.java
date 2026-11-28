package sa.engine.cesium;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import sa.engine.ImagerySource;
import sa.engine.TilesetSource;

/**
 * Bindings to the sa_cesium shim. Every call must come from the render thread.
 * Struct offsets mirror native/include/sa_cesium.h and are checked against the library at load.
 */
public final class CesiumNative implements AutoCloseable {

    public static final int ABI_VERSION = 2;

    private static final int EVENT_SIZE = 88;
    private static final int PRIMITIVE_SIZE = 232;
    private static final int OVERLAY_DESC_SIZE = 104;

    private static final Linker LINKER = Linker.nativeLinker();

    private final MethodHandle runtimeCreate;
    private final MethodHandle runtimeDestroy;
    private final MethodHandle runtimeTick;
    private final MethodHandle runtimeStats;
    private final MethodHandle nextEvent;
    private final MethodHandle nextLoadError;
    private final MethodHandle lastError;
    private final MethodHandle tilesetCreate;
    private final MethodHandle tilesetDestroy;
    private final MethodHandle tilesetAddOverlay;
    private final MethodHandle tilesetRemoveOverlay;
    private final MethodHandle tilesetLoad;
    private final MethodHandle tilesetProgress;
    private final MethodHandle viewCreate;
    private final MethodHandle viewDestroy;
    private final MethodHandle viewUpdate;
    private final MethodHandle viewTiles;
    private final MethodHandle viewPending;

    private final Arena arena = Arena.ofConfined();
    private final MemorySegment event = arena.allocate(EVENT_SIZE, 8);
    private final MemorySegment cameraBuf = arena.allocate(JAVA_DOUBLE, 13);
    private final MemorySegment errorBuf = arena.allocate(4096);
    private MemorySegment tileIds = arena.allocate(JAVA_LONG, 4096);
    private MemorySegment runtime;

    private CesiumNative(SymbolLookup lib, String cachePath, String userAgent) {
        MethodHandle abi = handle(lib, "sa_abi_version", FunctionDescriptor.of(JAVA_INT));
        MethodHandle sizeEvent = handle(lib, "sa_sizeof_event", FunctionDescriptor.of(JAVA_INT));
        MethodHandle sizePrim = handle(lib, "sa_sizeof_primitive", FunctionDescriptor.of(JAVA_INT));
        MethodHandle sizeDesc = handle(lib, "sa_sizeof_overlay_desc", FunctionDescriptor.of(JAVA_INT));
        try {
            int v = (int) abi.invokeExact();
            if (v != ABI_VERSION) {
                throw new IllegalStateException("sa_cesium ABI " + v + ", expected " + ABI_VERSION);
            }
            int e = (int) sizeEvent.invokeExact();
            int p = (int) sizePrim.invokeExact();
            int d = (int) sizeDesc.invokeExact();
            if (e != EVENT_SIZE || p != PRIMITIVE_SIZE || d != OVERLAY_DESC_SIZE) {
                throw new IllegalStateException("sa_cesium struct sizes " + e + "/" + p + "/" + d + " do not match");
            }
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }

        runtimeCreate = handle(lib, "sa_runtime_create", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
        runtimeDestroy = handle(lib, "sa_runtime_destroy", FunctionDescriptor.ofVoid(ADDRESS));
        runtimeTick = handle(lib, "sa_runtime_tick", FunctionDescriptor.ofVoid(ADDRESS));
        runtimeStats = handle(lib, "sa_runtime_stats", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        nextEvent = handle(lib, "sa_next_event", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        nextLoadError = handle(lib, "sa_next_load_error", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
        lastError = handle(lib, "sa_last_error", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        tilesetCreate = handle(lib, "sa_tileset_create",
            FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS));
        tilesetDestroy = handle(lib, "sa_tileset_destroy", FunctionDescriptor.ofVoid(ADDRESS));
        tilesetAddOverlay = handle(lib, "sa_tileset_add_overlay", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        tilesetRemoveOverlay = handle(lib, "sa_tileset_remove_overlay", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        tilesetLoad = handle(lib, "sa_tileset_load", FunctionDescriptor.ofVoid(ADDRESS));
        tilesetProgress = handle(lib, "sa_tileset_progress", FunctionDescriptor.of(JAVA_FLOAT, ADDRESS));
        viewCreate = handle(lib, "sa_view_create", FunctionDescriptor.of(ADDRESS, ADDRESS));
        viewDestroy = handle(lib, "sa_view_destroy", FunctionDescriptor.ofVoid(ADDRESS));
        viewUpdate = handle(lib, "sa_view_update", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_FLOAT));
        viewTiles = handle(lib, "sa_view_tiles", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
        viewPending = handle(lib, "sa_view_pending", FunctionDescriptor.of(JAVA_INT, ADDRESS));

        try (Arena call = Arena.ofConfined()) {
            runtime = (MemorySegment) runtimeCreate.invokeExact(cstr(call, cachePath), cstr(call, userAgent), 0);
        } catch (Throwable t) {
            throw rethrow(t);
        }
        if (runtime.address() == 0) {
            throw new IllegalStateException("sa_runtime_create failed: " + lastError());
        }
    }

    /** Finds the library next to the app, under -Dsa.native.dir, or on java.library.path. */
    public static CesiumNative load(String cachePath, String userAgent) {
        String file = System.mapLibraryName("sa_cesium");
        List<Path> candidates = new ArrayList<>();
        String dir = System.getProperty("sa.native.dir");
        if (dir != null && !dir.isBlank()) {
            candidates.add(Path.of(dir, file));
        }
        String home = System.getProperty("sa.home");
        if (home != null) {
            candidates.add(Path.of(home, "lib", file));
        }
        for (String p : System.getProperty("java.library.path", "").split(java.io.File.pathSeparator)) {
            if (!p.isBlank()) {
                candidates.add(Path.of(p, file));
            }
        }
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                SymbolLookup lib = SymbolLookup.libraryLookup(p, Arena.global());
                return new CesiumNative(lib, cachePath, userAgent);
            }
        }
        throw new IllegalStateException("cannot find " + file + " in " + candidates
            + "; build it with native/build.sh or set -Dsa.native.dir");
    }

    /** Requests this session: all of them, those that reached the network, and the network bytes. */
    public long[] stats() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(JAVA_LONG, 3);
            runtimeStats.invokeExact(runtime, out);
            return out.toArray(JAVA_LONG);
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public void tick() {
        try {
            runtimeTick.invokeExact(runtime);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Hands every queued event to the sink, oldest first. Returns how many there were. */
    public int drainEvents(TileEvents sink) {
        int count = 0;
        try {
            while ((int) nextEvent.invokeExact(runtime, event) != 0) {
                count++;
                dispatch(sink);
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw rethrow(t);
        }
        return count;
    }

    private void dispatch(TileEvents sink) {
        long tile = event.get(JAVA_LONG, 0);
        long raster = event.get(JAVA_LONG, 8);
        int kind = event.get(JAVA_INT, 64);
        int slot = event.get(JAVA_INT, 68);
        int overlayId = event.get(JAVA_INT, 72);
        switch (kind) {
            case 1 -> {
                int n = event.get(JAVA_INT, 76);
                MemorySegment prims = event.get(ADDRESS, 16).reinterpret((long) n * PRIMITIVE_SIZE);
                List<NativePrimitive> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    list.add(readPrimitive(prims.asSlice((long) i * PRIMITIVE_SIZE, PRIMITIVE_SIZE)));
                }
                sink.tileReady(tile, list);
            }
            case 2 -> sink.tileFree(tile);
            case 3 -> sink.rasterReady(raster, overlayId, event.get(JAVA_INT, 80), event.get(JAVA_INT, 84),
                event.get(ADDRESS, 24).address());
            case 4 -> sink.rasterFree(raster);
            case 5 -> sink.rasterAttach(tile, slot, raster, overlayId, event.get(JAVA_DOUBLE, 32),
                event.get(JAVA_DOUBLE, 40), event.get(JAVA_DOUBLE, 48), event.get(JAVA_DOUBLE, 56));
            case 6 -> sink.rasterDetach(tile, slot, raster);
            default -> throw new IllegalStateException("unknown sa_cesium event kind " + kind);
        }
    }

    private static NativePrimitive readPrimitive(MemorySegment s) {
        double[] model = new double[16];
        for (int i = 0; i < 16; i++) {
            model[i] = s.get(JAVA_DOUBLE, i * 8L);
        }
        long[] overlay = new long[4];
        for (int i = 0; i < 4; i++) {
            overlay[i] = s.get(ADDRESS, 144 + i * 8L).address();
        }
        float[] color = new float[4];
        for (int i = 0; i < 4; i++) {
            color[i] = s.get(JAVA_FLOAT, 200 + i * 4L);
        }
        return new NativePrimitive(model, s.get(ADDRESS, 128).address(), s.get(ADDRESS, 136).address(), overlay,
            s.get(ADDRESS, 176).address(), s.get(ADDRESS, 184).address(), s.get(ADDRESS, 192).address(), color,
            s.get(JAVA_INT, 216), s.get(JAVA_INT, 220), s.get(JAVA_INT, 224), s.get(JAVA_INT, 228));
    }

    public Optional<String> nextLoadError() {
        try {
            int n = (int) nextLoadError.invokeExact(runtime, errorBuf, (int) errorBuf.byteSize());
            return n == 0 ? Optional.empty() : Optional.of(errorBuf.getString(0));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public long createTileset(TilesetSource source) {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment ts;
            switch (source) {
                case TilesetSource.Ellipsoid e ->
                    ts = (MemorySegment) tilesetCreate.invokeExact(runtime, 0, MemorySegment.NULL, 0L,
                        MemorySegment.NULL, MemorySegment.NULL);
                case TilesetSource.Url u ->
                    ts = (MemorySegment) tilesetCreate.invokeExact(runtime, 1, cstr(call, u.url()), 0L,
                        MemorySegment.NULL, cstr(call, headerLines(u.headers())));
                case TilesetSource.Ion i ->
                    ts = (MemorySegment) tilesetCreate.invokeExact(runtime, 2, MemorySegment.NULL, i.assetId(),
                        cstr(call, i.token()), MemorySegment.NULL);
                case TilesetSource.GooglePhotorealistic g -> {
                    TilesetSource.Url u = g.asUrl();
                    ts = (MemorySegment) tilesetCreate.invokeExact(runtime, 1, cstr(call, u.url()), 0L,
                        MemorySegment.NULL, MemorySegment.NULL);
                }
            }
            if (ts.address() == 0) {
                throw new IllegalStateException("tileset " + source.name() + ": " + lastError());
            }
            return ts.address();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public void destroyTileset(long ts) {
        try {
            tilesetDestroy.invokeExact(seg(ts));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Returns the overlay id Cesium will tag its rasters with. */
    public int addOverlay(long ts, ImagerySource src) {
        try (Arena call = Arena.ofConfined()) {
            MemorySegment d = call.allocate(OVERLAY_DESC_SIZE, 8);
            put(call, d, 0, src.name());
            put(call, d, 16, headerLines(src.headers()));
            switch (src) {
                case ImagerySource.UrlTemplate u -> {
                    put(call, d, 8, toCesiumTemplate(u.url()));
                    put(call, d, 64, u.credit());
                    ints(d, 1, u.minLevel(), u.maxLevel(), u.tileSize(), u.geographic());
                }
                case ImagerySource.Wms w -> {
                    put(call, d, 8, w.url());
                    put(call, d, 32, w.layers());
                    put(call, d, 56, w.format());
                    put(call, d, 64, w.credit());
                    ints(d, 2, 0, w.maxLevel(), 0, false);
                }
                case ImagerySource.Wmts w -> {
                    put(call, d, 8, w.url());
                    put(call, d, 32, w.layer());
                    put(call, d, 40, w.style());
                    put(call, d, 48, w.tileMatrixSet());
                    put(call, d, 56, w.format());
                    put(call, d, 64, w.credit());
                    ints(d, 3, 0, w.maxLevel(), 0, w.geographic());
                }
                case ImagerySource.Tms t -> {
                    put(call, d, 8, t.url());
                    put(call, d, 56, t.fileExtension());
                    put(call, d, 64, t.credit());
                    ints(d, 4, 0, t.maxLevel(), 0, false);
                }
                case ImagerySource.Bing b -> {
                    put(call, d, 24, b.key());
                    put(call, d, 32, b.style());
                    ints(d, 5, 0, 0, 0, false);
                }
                case ImagerySource.Ion i -> {
                    put(call, d, 24, i.token());
                    put(call, d, 40, i.options());
                    d.set(JAVA_LONG, 72, i.assetId());
                    ints(d, 6, 0, 0, 0, false);
                }
                case ImagerySource.Azure a -> {
                    put(call, d, 24, a.key());
                    put(call, d, 32, a.tilesetId());
                    ints(d, 8, 0, 0, 0, false);
                }
                case ImagerySource.Google2D g -> {
                    put(call, d, 24, g.key());
                    put(call, d, 32, g.mapType());
                    put(call, d, 40, g.layerTypes() == null ? null : String.join(",", g.layerTypes()));
                    ints(d, 7, 0, 0, 0, false);
                }
            }
            int id = (int) tilesetAddOverlay.invokeExact(seg(ts), d);
            if (id < 0) {
                throw new IllegalStateException("overlay " + src.name() + ": " + lastError());
            }
            return id;
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public void removeOverlay(long ts, int overlayId) {
        try {
            int ignored = (int) tilesetRemoveOverlay.invokeExact(seg(ts), overlayId);
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public void loadTiles(long ts) {
        try {
            tilesetLoad.invokeExact(seg(ts));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public float progress(long ts) {
        try {
            return (float) tilesetProgress.invokeExact(seg(ts));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public long createView(long ts) {
        try {
            return ((MemorySegment) viewCreate.invokeExact(seg(ts))).address();
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public void destroyView(long view) {
        try {
            viewDestroy.invokeExact(seg(view));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    /** Updates selection for one view and returns the ids of the tiles to draw. */
    public long[] updateView(long view, double[] camera, float dt) {
        try {
            MemorySegment.copy(camera, 0, cameraBuf, JAVA_DOUBLE, 0, 13);
            int n = (int) viewUpdate.invokeExact(seg(view), cameraBuf, dt);
            if (n < 0) {
                throw new IllegalStateException("view update: " + lastError());
            }
            if (n > tileIds.byteSize() / 8) {
                tileIds = arena.allocate(JAVA_LONG, n * 2L);
            }
            int got = (int) viewTiles.invokeExact(seg(view), tileIds, (int) (tileIds.byteSize() / 8));
            return tileIds.asSlice(0, got * 8L).toArray(JAVA_LONG);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    public int pending(long view) {
        try {
            return (int) viewPending.invokeExact(seg(view));
        } catch (Throwable t) {
            throw rethrow(t);
        }
    }

    @Override
    public void close() {
        if (runtime != null && runtime.address() != 0) {
            try {
                runtimeDestroy.invokeExact(runtime);
            } catch (Throwable t) {
                throw rethrow(t);
            } finally {
                runtime = null;
                arena.close();
            }
        }
    }

    private String lastError() {
        try {
            int ignored = (int) lastError.invokeExact(errorBuf, (int) errorBuf.byteSize());
            return errorBuf.getString(0);
        } catch (Throwable t) {
            return "(no message: " + t + ")";
        }
    }

    /**
     * We take XYZ placeholders as everyone writes them: {y} counts rows from the north, {-y} from the
     * south. Cesium's {y} counts from the south and {reverseY} from the north.
     */
    static String toCesiumTemplate(String url) {
        // ArcGIS export URLs ask for the tile's Web Mercator bounds in one placeholder; Cesium names each edge
        return url.replace("{bbox-epsg-3857}", "{minimumX},{minimumY},{maximumX},{maximumY}")
            .replace("{-y}", "\u0000").replace("{y}", "{reverseY}").replace("\u0000", "{y}");
    }

    private static MemorySegment seg(long address) {
        if (address == 0) {
            throw new IllegalArgumentException("null native handle");
        }
        return MemorySegment.ofAddress(address);
    }

    private static void put(Arena a, MemorySegment d, long off, String s) {
        d.set(ADDRESS, off, s == null ? MemorySegment.NULL : a.allocateFrom(s));
    }

    private static void ints(MemorySegment d, int kind, int min, int max, int tile, boolean geographic) {
        d.set(JAVA_INT, 80, kind);
        d.set(JAVA_INT, 84, min);
        d.set(JAVA_INT, 88, max);
        d.set(JAVA_INT, 92, tile);
        d.set(JAVA_INT, 96, geographic ? 1 : 0);
    }

    private static MemorySegment cstr(Arena a, String s) {
        return s == null ? MemorySegment.NULL : a.allocateFrom(s);
    }

    static String headerLines(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        return headers.entrySet().stream()
            .peek(e -> {
                if (e.getKey().contains("\n") || e.getValue().contains("\n") || e.getKey().contains(":")) {
                    throw new IllegalArgumentException("bad header " + e.getKey());
                }
            })
            .map(e -> e.getKey() + ": " + e.getValue())
            .collect(Collectors.joining("\n"));
    }

    private static MethodHandle handle(SymbolLookup lib, String name, FunctionDescriptor fd) {
        MemorySegment sym = lib.find(name).orElseThrow(() -> new IllegalStateException("sa_cesium lacks " + name));
        return LINKER.downcallHandle(sym, fd);
    }

    private static RuntimeException rethrow(Throwable t) {
        if (t instanceof RuntimeException r) {
            return r;
        }
        if (t instanceof Error e) {
            throw e;
        }
        return new IllegalStateException(t);
    }

    static String platformTag() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        String o = os.contains("win") ? "windows" : os.contains("mac") ? "macos" : "linux";
        String a = arch.contains("aarch64") || arch.contains("arm64") ? "arm64" : "x64";
        return o + "-" + a;
    }
}
