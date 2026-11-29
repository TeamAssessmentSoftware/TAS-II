package sa.engine;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** One globe view with its own camera, size and layers. */
public final class GlobeView implements AutoCloseable {

    private final GlobeEngine engine;
    private final int id;
    private final AtomicReference<CameraState> camera;
    private volatile double ground;
    private volatile double scale = 1;
    // Logical camera for the frame being rendered, kept by the render thread until it publishes.
    private Camera rendering;
    private final List<Consumer<Frame>> listeners = new CopyOnWriteArrayList<>();
    private volatile int width = 640;
    private volatile int height = 480;
    private volatile boolean dirty = true;
    private volatile Frame lastFrame;
    private final Map<LayerId, Float> opacity = new java.util.concurrent.ConcurrentHashMap<>();

    // Render thread state.
    Object target;
    final Map<Object, Long> nativeViews = new HashMap<>();
    private final BufferedImage[] images = new BufferedImage[3];
    private int next;
    private long frames;
    final AtomicInteger painting = new AtomicInteger(-1);
    int tail;
    // Load start time and request counts for the log.
    long loadingSince;
    long[] statsAtStart;
    long lastRender;

    GlobeView(GlobeEngine engine, int id, CameraState initial) {
        this.engine = engine;
        this.id = id;
        this.camera = new AtomicReference<>(initial);
    }

    public int id() {
        return id;
    }

    public CameraState camera() {
        return camera.get();
    }

    /** Sets the ground height under the eye, which keeps nearby terrain inside the near plane. */
    public void setGround(double height) {
        ground = height;
    }

    /** Sets the camera, called only by CameraController. */
    public void setCamera(CameraState state) {
        camera.set(state);
        requestFrame();
    }

    /** Sets how many device pixels make one logical pixel, so scaled screens get a sharp globe. */
    public void setPixelScale(double s) {
        if (s > 0 && s != scale) {
            scale = s;
            requestFrame();
        }
    }

    public void resize(int w, int h) {
        if (w <= 0 || h <= 0 || (w == width && h == height)) {
            return;
        }
        width = w;
        height = h;
        requestFrame();
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Current camera, for picking between frames. */
    public Camera currentCamera() {
        return new Camera(camera.get(), width, height, ground);
    }

    public Frame lastFrame() {
        return lastFrame;
    }

    public void setLayerVisible(LayerId layer, boolean visible) {
        setLayerOpacity(layer, visible ? 1f : 0f);
    }

    public void setLayerOpacity(LayerId layer, float alpha) {
        opacity.put(layer, Math.max(0f, Math.min(1f, alpha)));
        requestFrame();
    }

    public float layerOpacity(LayerId layer) {
        return opacity.getOrDefault(layer, 1f);
    }

    public void addFrameListener(Consumer<Frame> l) {
        listeners.add(l);
    }

    public void removeFrameListener(Consumer<Frame> l) {
        listeners.remove(l);
    }

    public void requestFrame() {
        dirty = true;
        engine.wake();
    }

    /** Marks a frame's image as in use while painting. */
    public void beginPaint(Frame f) {
        for (int i = 0; i < images.length; i++) {
            if (images[i] == f.image()) {
                painting.set(i);
                return;
            }
        }
    }

    public void endPaint() {
        painting.set(-1);
    }

    @Override
    public void close() {
        engine.closeView(this);
    }

    // Render thread from here on.

    boolean takeDirty() {
        boolean d = dirty;
        dirty = false;
        return d;
    }

    // Camera in device pixels for drawing, while published frames carry one in logical pixels.
    Camera frameCamera() {
        CameraState s = camera.get();
        int w = width;
        int h = height;
        double g = ground;
        rendering = new Camera(s, w, h, g);
        return new Camera(s, Math.max(1, (int) Math.round(w * scale)), Math.max(1, (int) Math.round(h * scale)), g);
    }

    int[] backBuffer(int w, int h) {
        int painted = painting.get();
        Frame shown = lastFrame;
        for (int k = 0; k < images.length; k++) {
            int i = (next + k) % images.length;
            if (i == painted || (shown != null && images[i] == shown.image())) {
                continue;
            }
            if (images[i] == null || images[i].getWidth() != w || images[i].getHeight() != h) {
                images[i] = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            }
            next = i;
            return ((DataBufferInt) images[i].getRaster().getDataBuffer()).getData();
        }
        throw new IllegalStateException("no free frame buffer");
    }

    void publish(Camera cam, boolean loading) {
        Frame f = new Frame(images[next], rendering != null ? rendering : cam, loading, ++frames);
        next = (next + 1) % images.length;
        lastFrame = f;
        for (Consumer<Frame> l : listeners) {
            l.accept(f);
        }
    }
}
