package sa.engine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.engine.cesium.CesiumNative;
import sa.engine.gl.GlContext;
import sa.engine.gl.GlRenderer;
import sa.engine.gl.GpuStore;

/** Render thread that owns the GL context and every Cesium Native call. */
public final class GlobeEngine implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GlobeEngine.class);
    // Redraw interval while tiles load.
    private static final long LOADING_FRAME_MS = 50;
    // Stops drawing a view that waits this long with no tile arriving and no request starting.
    private static final long STALL_MS = 20_000;
    private static final int TAIL_FRAMES = 3;

    private final LinkedBlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();
    private final List<GlobeView> views = new CopyOnWriteArrayList<>();
    private final List<Consumer<String>> errorListeners = new CopyOnWriteArrayList<>();
    private final AtomicInteger nextViewId = new AtomicInteger(1);
    private final AtomicInteger nextLayerId = new AtomicInteger(1);
    private final Thread thread;
    private volatile boolean running = true;
    private volatile String rendererInfo = "";

    // Render thread only.
    private GlContext context;
    private CesiumNative cesium;
    // Latest request counts for OpenGL Info.
    private volatile long[] lastStats;
    // Render thread only.
    private long lastActivity = System.currentTimeMillis();
    private GpuStore store;
    private GlRenderer renderer;
    private Tileset base;
    private final Map<LayerId, Imagery> imagery = new LinkedHashMap<>();
    private final Map<LayerId, Tileset> models = new LinkedHashMap<>();
    private long lastTick = System.nanoTime();

    private static final class Tileset {
        final long handle;
        final TilesetSource source;

        Tileset(long handle, TilesetSource source) {
            this.handle = handle;
            this.source = source;
        }
    }

    private static final class Imagery {
        final ImagerySource source;
        int overlayId;
        int replacingId = -1;
        long nextRefresh;
        long swapDeadline;

        Imagery(ImagerySource source, int overlayId) {
            this.source = source;
            this.overlayId = overlayId;
            if (source.refreshSeconds() > 0) {
                nextRefresh = System.currentTimeMillis() + source.refreshSeconds() * 1000L;
            }
        }
    }

    private GlobeEngine(Path cacheFile, String userAgent, CompletableFuture<Void> ready) {
        thread = new Thread(() -> run(cacheFile, userAgent, ready), "sa-render");
        thread.setDaemon(true);
    }

    /** Starts the render thread and waits for the GL context and Cesium runtime. */
    public static GlobeEngine start(Path cacheFile, String userAgent) throws EngineException {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        GlobeEngine engine = new GlobeEngine(cacheFile, userAgent, ready);
        engine.thread.start();
        try {
            ready.get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new EngineException("globe engine failed to start: " + e.getCause().getMessage(), e.getCause());
        } catch (TimeoutException e) {
            engine.close();
            throw new EngineException("globe engine did not start within 30 s", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EngineException("interrupted while starting the globe engine", e);
        }
        return engine;
    }

    public String rendererInfo() {
        return rendererInfo;
    }

    /** Tile request counts for this session. */
    public long[] networkStats() {
        long[] s = lastStats;
        return s == null ? new long[3] : s.clone();
    }

    // Logs how long each load took and what it cost.
    private void logLoad(GlobeView v, boolean loading, long[] beforeFrame) {
        long[] now = cesium.stats();
        lastStats = now;
        if (loading && v.statsAtStart == null) {
            v.loadingSince = System.nanoTime();
            v.statsAtStart = beforeFrame;
        } else if (!loading && v.statsAtStart != null) {
            long[] was = v.statsAtStart;
            LOG.info("view {} loaded in {} ms: {} requests, {} from the network, {} KB", v.id(),
                (System.nanoTime() - v.loadingSince) / 1_000_000, now[0] - was[0], now[1] - was[1],
                (now[2] - was[2]) / 1024);
            v.statsAtStart = null;
        }
    }

    public void addErrorListener(Consumer<String> l) {
        errorListeners.add(l);
    }

    public GlobeView createView(CameraState initial) {
        GlobeView v = new GlobeView(this, nextViewId.getAndIncrement(), initial);
        views.add(v);
        post(() -> v.target = renderer.createTarget(v.width(), v.height()));
        v.requestFrame();
        return v;
    }

    void closeView(GlobeView v) {
        views.remove(v);
        post(() -> {
            v.nativeViews.values().forEach(cesium::destroyView);
            v.nativeViews.clear();
            if (v.target != null) {
                renderer.destroyTarget(v.target);
                v.target = null;
            }
        });
    }

    /** Adds a draped raster layer on top of the others. */
    public LayerId addImagery(ImagerySource source) {
        LayerId id = new LayerId(nextLayerId.getAndIncrement());
        post(() -> {
            try {
                imagery.put(id, new Imagery(source, cesium.addOverlay(base.handle, TimeTokens.resolve(source, java.time.Instant.now()))));
            } catch (RuntimeException e) {
                report("Could not add " + source.name() + ": " + e.getMessage());
            }
            views.forEach(GlobeView::requestFrame);
        });
        return id;
    }

    public void removeImagery(LayerId id) {
        post(() -> {
            Imagery layer = imagery.remove(id);
            if (layer != null) {
                cesium.removeOverlay(base.handle, layer.overlayId);
                if (layer.replacingId >= 0) {
                    cesium.removeOverlay(base.handle, layer.replacingId);
                }
            }
            views.forEach(GlobeView::requestFrame);
        });
    }

    /** Sets the imagery draw order, bottom first. */
    public void orderImagery(List<LayerId> bottomFirst) {
        post(() -> {
            Map<LayerId, Imagery> reordered = new LinkedHashMap<>();
            for (LayerId id : bottomFirst) {
                Imagery l = imagery.get(id);
                if (l != null) {
                    reordered.put(id, l);
                }
            }
            imagery.forEach(reordered::putIfAbsent);
            imagery.clear();
            imagery.putAll(reordered);
            views.forEach(GlobeView::requestFrame);
        });
    }

    /** Replaces the globe surface. */
    public void setSurface(TilesetSource source) {
        post(() -> {
            Tileset next;
            try {
                next = new Tileset(cesium.createTileset(source), source);
            } catch (RuntimeException e) {
                report("Could not load terrain " + source.name() + ": " + e.getMessage());
                return;
            }
            Tileset old = base;
            for (GlobeView v : views) {
                Long nv = v.nativeViews.remove(old);
                if (nv != null) {
                    cesium.destroyView(nv);
                }
            }
            base = next;
            for (Imagery l : imagery.values()) {
                l.overlayId = cesium.addOverlay(base.handle, TimeTokens.resolve(l.source, java.time.Instant.now()));
                l.replacingId = -1;
            }
            cesium.destroyTileset(old.handle);
            views.forEach(GlobeView::requestFrame);
        });
    }

    /** Adds a 3D tileset. */
    public LayerId addTileset(TilesetSource source) {
        LayerId id = new LayerId(nextLayerId.getAndIncrement());
        post(() -> {
            try {
                models.put(id, new Tileset(cesium.createTileset(source), source));
            } catch (RuntimeException e) {
                report("Could not load " + source.name() + ": " + e.getMessage());
            }
            views.forEach(GlobeView::requestFrame);
        });
        return id;
    }

    public void removeTileset(LayerId id) {
        post(() -> {
            Tileset t = models.remove(id);
            if (t == null) {
                return;
            }
            for (GlobeView v : views) {
                Long nv = v.nativeViews.remove(t);
                if (nv != null) {
                    cesium.destroyView(nv);
                }
            }
            cesium.destroyTileset(t.handle);
            views.forEach(GlobeView::requestFrame);
        });
    }

    void wake() {
        tasks.offer(() -> {
        });
    }

    private void post(Runnable r) {
        if (!running) {
            return;
        }
        tasks.offer(r);
    }

    private void report(String message) {
        LOG.warn(message);
        for (Consumer<String> l : errorListeners) {
            l.accept(message);
        }
    }

    private void run(Path cacheFile, String userAgent, CompletableFuture<Void> ready) {
        try {
            context = GlContext.createOffscreen();
            rendererInfo = context.describe();
            LOG.info("globe renderer: {}", rendererInfo);
            if (cacheFile != null) {
                Files.createDirectories(cacheFile.getParent());
            }
            cesium = CesiumNative.load(cacheFile == null ? null : cacheFile.toString(), userAgent);
            store = new GpuStore();
            renderer = new GlRenderer(store);
            base = new Tileset(cesium.createTileset(new TilesetSource.Ellipsoid("Ellipsoid")),
                new TilesetSource.Ellipsoid("Ellipsoid"));
            ready.complete(null);
        } catch (Throwable t) {
            LOG.error("globe engine start failed", t);
            ready.completeExceptionally(t);
            shutdownOnThread();
            return;
        }
        try {
            loop();
        } catch (Throwable t) {
            LOG.error("render thread stopped", t);
            report("The globe stopped drawing: " + t.getMessage());
        } finally {
            shutdownOnThread();
        }
    }

    private void loop() throws InterruptedException {
        while (running) {
            long wait = nextWaitMillis();
            Runnable task = wait < 0 ? tasks.take() : tasks.poll(wait, TimeUnit.MILLISECONDS);
            while (task != null) {
                task.run();
                task = tasks.poll();
            }
            if (!running) {
                break;
            }
            frame();
        }
    }

    // Returns -1 when idle until a task arrives.
    private long nextWaitMillis() {
        long now = System.currentTimeMillis();
        long wait = -1;
        for (GlobeView v : views) {
            if (v.tail > 0) {
                long due = Math.max(0, v.lastRender + LOADING_FRAME_MS - now);
                wait = wait < 0 ? due : Math.min(wait, due);
            }
        }
        for (Imagery l : imagery.values()) {
            if (l.nextRefresh > 0) {
                long due = Math.max(0, l.nextRefresh - now);
                wait = wait < 0 ? due : Math.min(wait, due);
            }
        }
        return wait;
    }

    private void frame() {
        long now = System.nanoTime();
        float dt = (float) ((now - lastTick) / 1e9);
        lastTick = now;
        cesium.tick();
        refreshLiveLayers();

        List<GlobeView> drawing = new ArrayList<>();
        long nowMs = System.currentTimeMillis();
        for (GlobeView v : views) {
            boolean dirty = v.takeDirty();
            if (dirty) {
                lastActivity = System.currentTimeMillis();
            }
            boolean due = v.tail > 0 && nowMs - v.lastRender >= LOADING_FRAME_MS;
            if ((dirty || due) && v.target != null) {
                drawing.add(v);
            }
        }
        if (drawing.isEmpty()) {
            drainEvents();
            return;
        }

        Map<GlobeView, Camera> cams = new LinkedHashMap<>();
        Map<GlobeView, List<long[]>> lists = new LinkedHashMap<>();
        Map<GlobeView, Integer> pending = new LinkedHashMap<>();
        List<Tileset> all = new ArrayList<>();
        all.add(base);
        all.addAll(models.values());
        // Counts before this frame's requests.
        long[] beforeFrame = cesium.stats();
        for (GlobeView v : drawing) {
            Camera cam = v.frameCamera();
            cams.put(v, cam);
            double[] vs = cam.viewStateArray();
            List<long[]> tileLists = new ArrayList<>();
            int waiting = 0;
            // Hidden 3D layers are neither loaded nor drawn.
            List<Tileset> shown = new ArrayList<>();
            shown.add(base);
            models.forEach((id, t) -> {
                if (v.layerOpacity(id) > 0f) {
                    shown.add(t);
                }
            });
            for (Tileset t : shown) {
                long nv = v.nativeViews.computeIfAbsent(t, k -> cesium.createView(t.handle));
                tileLists.add(cesium.updateView(nv, vs, dt));
                waiting += cesium.pending(nv);
            }
            lists.put(v, tileLists);
            pending.put(v, waiting);
        }
        for (Tileset t : all) {
            cesium.loadTiles(t.handle);
        }
        int events = drainEvents();
        long nowActive = System.currentTimeMillis();
        if (events > 0 || cesium.stats()[0] != beforeFrame[0]) {
            lastActivity = nowActive;
        }
        boolean stalled = nowActive - lastActivity > STALL_MS;

        for (GlobeView v : drawing) {
            Camera cam = cams.get(v);
            List<GlRenderer.Layer> layers = new ArrayList<>();
            for (Map.Entry<LayerId, Imagery> e : imagery.entrySet()) {
                float alpha = v.layerOpacity(e.getKey());
                layers.add(new GlRenderer.Layer(e.getValue().overlayId, alpha));
                if (e.getValue().replacingId >= 0) {
                    layers.add(new GlRenderer.Layer(e.getValue().replacingId, alpha));
                }
            }
            int[] dst = v.backBuffer(cam.width(), cam.height());
            renderer.draw(v.target, cam, lists.get(v), layers, dst);
            boolean loading = pending.get(v) > 0 && !stalled;
            logLoad(v, loading, beforeFrame);
            v.tail = loading ? TAIL_FRAMES : Math.max(0, v.tail - 1);
            v.lastRender = System.currentTimeMillis();
            v.publish(cam, loading);
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("frame: {} layers={} pending={}", store.stats(),
                imagery.values().stream().map(l -> l.overlayId).toList(), pending.values());
        }
    }

    private int drainEvents() {
        int count = cesium.drainEvents(store);
        Optional<String> err;
        while ((err = cesium.nextLoadError()).isPresent()) {
            report(err.get());
        }
        return count;
    }

    // Swaps in a fresh copy of each live layer once it has drawn.
    private void refreshLiveLayers() {
        long now = System.currentTimeMillis();
        for (Imagery l : imagery.values()) {
            if (l.nextRefresh > 0 && now >= l.nextRefresh && l.replacingId < 0) {
                try {
                    int fresh = cesium.addOverlay(base.handle, TimeTokens.resolve(l.source, java.time.Instant.now()));
                    l.replacingId = l.overlayId;
                    l.overlayId = fresh;
                    l.swapDeadline = now + 20_000;
                } catch (RuntimeException e) {
                    report("Refresh of " + l.source.name() + " failed: " + e.getMessage());
                }
                l.nextRefresh = now + l.source.refreshSeconds() * 1000L;
                views.forEach(GlobeView::requestFrame);
            }
            if (l.replacingId >= 0 && now >= l.swapDeadline) {
                cesium.removeOverlay(base.handle, l.replacingId);
                l.replacingId = -1;
            }
        }
    }

    private void shutdownOnThread() {
        try {
            if (cesium != null) {
                for (GlobeView v : views) {
                    v.nativeViews.values().forEach(cesium::destroyView);
                    v.nativeViews.clear();
                }
                for (Tileset t : models.values()) {
                    cesium.destroyTileset(t.handle);
                }
                models.clear();
                if (base != null) {
                    cesium.destroyTileset(base.handle);
                }
                cesium.drainEvents(store == null ? new GpuStore() : store);
                cesium.close();
            }
            if (store != null) {
                store.clear();
            }
            if (renderer != null) {
                for (GlobeView v : views) {
                    if (v.target != null) {
                        renderer.destroyTarget(v.target);
                    }
                }
                renderer.close();
            }
        } catch (Throwable t) {
            LOG.warn("globe engine shutdown was not clean", t);
        } finally {
            if (context != null) {
                context.close();
            }
        }
    }

    @Override
    public void close() {
        if (!running) {
            return;
        }
        running = false;
        tasks.offer(() -> {
        });
        try {
            thread.join(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
