package sa.engine.gl;

import java.nio.IntBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.egl.EGL;
import org.lwjgl.egl.EGL10;
import org.lwjgl.egl.EGL12;
import org.lwjgl.egl.EXTDeviceEnumeration;
import org.lwjgl.egl.EXTDeviceQuery;
import org.lwjgl.egl.EXTPlatformBase;
import org.lwjgl.egl.EGLCapabilities;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;

/** Linux: EGL without a window. Tries Mesa's surfaceless platform, then the default display. */
final class EglContext implements GlContext {

    private static final int EGL_NONE = 0x3038;
    private static final int EGL_SURFACE_TYPE = 0x3033;
    private static final int EGL_PBUFFER_BIT = 0x0001;
    private static final int EGL_RENDERABLE_TYPE = 0x3040;
    private static final int EGL_OPENGL_BIT = 0x0008;
    private static final int EGL_RED_SIZE = 0x3024;
    private static final int EGL_GREEN_SIZE = 0x3023;
    private static final int EGL_BLUE_SIZE = 0x3022;
    private static final int EGL_ALPHA_SIZE = 0x3021;
    private static final int EGL_DEPTH_SIZE = 0x3025;
    private static final int EGL_WIDTH = 0x3057;
    private static final int EGL_HEIGHT = 0x3056;
    private static final int EGL_OPENGL_API = 0x30A2;
    private static final int EGL_CONTEXT_MAJOR_VERSION = 0x3098;
    private static final int EGL_CONTEXT_MINOR_VERSION = 0x30FB;
    private static final int EGL_CONTEXT_OPENGL_PROFILE_MASK = 0x30FD;
    private static final int EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT = 0x1;
    private static final int EGL_PLATFORM_SURFACELESS_MESA = 0x31DD;
    private static final int EGL_EXTENSIONS = 0x3055;
    private static final int EGL_PLATFORM_DEVICE_EXT = 0x313F;

    private final long display;
    private final long context;
    private final long surface;
    private final String platform;

    private EglContext(long display, long context, long surface, String platform) {
        this.display = display;
        this.context = context;
        this.surface = surface;
        this.platform = platform;
    }

    /**
     * Tries every way to an off-screen OpenGL 4.1 context until one works: each hardware GPU the driver lists
     * (NVIDIA, AMD, Intel, both GPUs of a hybrid laptop), then Mesa's surfaceless and default displays, then
     * Mesa's software renderer, so an unusable entry or a GPU too old for 4.1 still leaves a working globe.
     * NVIDIA's default display crashed under XWayland and Xvfb on a GTX 950, which is why devices come first.
     */
    static EglContext create() {
        EGLCapabilities client = EGL.getCapabilities();
        String ext = java.util.Objects.toString(EGL10.eglQueryString(0L, EGL_EXTENSIONS), "");
        // LWJGL's per-extension flags read false under libglvnd even when the extension is there, so the
        // extension string and the function addresses decide
        boolean platformBase = client.eglGetPlatformDisplayEXT != 0L && ext.contains("EGL_EXT_platform_base");
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<java.util.function.LongSupplier> displays = new java.util.ArrayList<>();
        long[] software = {0L};
        if (platformBase && ext.contains("EGL_EXT_platform_device") && client.eglQueryDevicesEXT != 0L
            && client.eglQueryDeviceStringEXT != 0L) {
            for (long d : devices()) {
                String dext = EXTDeviceQuery.eglQueryDeviceStringEXT(d, EGL_EXTENSIONS);
                if (dext != null && dext.contains("EGL_MESA_device_software")) {
                    software[0] = software[0] == 0L ? d : software[0];
                } else {
                    names.add("device");
                    displays.add(() -> EXTPlatformBase.eglGetPlatformDisplayEXT(EGL_PLATFORM_DEVICE_EXT, d,
                        (IntBuffer) null));
                }
            }
        }
        if (platformBase && ext.contains("EGL_MESA_platform_surfaceless")) {
            names.add("surfaceless");
            // surfaceless takes a null native display, which LWJGL's checked wrapper refuses, so the entry point
            // is called directly
            long fn = client.eglGetPlatformDisplayEXT;
            displays.add(() -> org.lwjgl.system.JNI.callPPP(EGL_PLATFORM_SURFACELESS_MESA, 0L, 0L, fn));
        }
        names.add("default");
        displays.add(() -> EGL10.eglGetDisplay(0L));
        if (software[0] != 0L) {
            names.add("software");
            displays.add(() -> EXTPlatformBase.eglGetPlatformDisplayEXT(EGL_PLATFORM_DEVICE_EXT, software[0],
                (IntBuffer) null));
        }
        IllegalStateException last = new IllegalStateException("EGL: no display could be initialised");
        for (int i = 0; i < displays.size(); i++) {
            long dpy = displays.get(i).getAsLong();
            if (dpy == 0L) {
                continue;
            }
            try {
                return open(dpy, names.get(i));
            } catch (IllegalStateException e) {
                org.slf4j.LoggerFactory.getLogger(EglContext.class).info("EGL {} not usable: {}", names.get(i),
                    e.getMessage());
                last = e;
            }
        }
        throw last;
    }

    // one display: initialise, pick a config and make a 4.1 core context current, or throw saying why not
    private static EglContext open(long dpy, String platform) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer major = stack.mallocInt(1);
            IntBuffer minor = stack.mallocInt(1);
            if (!EGL10.eglInitialize(dpy, major, minor)) {
                throw new IllegalStateException("cannot initialise (error 0x" + Integer.toHexString(EGL10.eglGetError()) + ")");
            }
            EGLCapabilities caps = EGL.createDisplayCapabilities(dpy, major.get(0), minor.get(0));
            if (!EGL12.eglBindAPI(EGL_OPENGL_API)) {
                throw new IllegalStateException("desktop OpenGL is not available");
            }
            boolean surfaceless = caps.EGL_KHR_surfaceless_context;
            IntBuffer cfgAttribs = stack.ints(
                EGL_SURFACE_TYPE, surfaceless ? 0 : EGL_PBUFFER_BIT,
                EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24,
                EGL_NONE);
            PointerBuffer configs = stack.mallocPointer(1);
            IntBuffer num = stack.mallocInt(1);
            if (!EGL10.eglChooseConfig(dpy, cfgAttribs, configs, num) || num.get(0) < 1) {
                throw new IllegalStateException("no OpenGL config");
            }
            long config = configs.get(0);
            IntBuffer ctxAttribs = stack.ints(
                EGL_CONTEXT_MAJOR_VERSION, 4, EGL_CONTEXT_MINOR_VERSION, 1,
                EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT,
                EGL_NONE);
            long ctx = EGL10.eglCreateContext(dpy, config, 0L, ctxAttribs);
            if (ctx == 0) {
                throw new IllegalStateException("could not create a 4.1 core context (error 0x"
                    + Integer.toHexString(EGL10.eglGetError()) + ")");
            }
            long surf = 0;
            if (!surfaceless) {
                surf = EGL10.eglCreatePbufferSurface(dpy, config, stack.ints(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE));
            }
            if (!EGL10.eglMakeCurrent(dpy, surf, surf, ctx)) {
                EGL10.eglDestroyContext(dpy, ctx);
                throw new IllegalStateException("make current failed (error 0x"
                    + Integer.toHexString(EGL10.eglGetError()) + ")");
            }
            // GL entry points come from EGL, not GLX, so no X display is needed
            GL.create(EGL.getFunctionProvider());
            return new EglContext(dpy, ctx, surf, platform);
        }
    }

    // every EGL device the drivers list: NVIDIA's, Mesa's for each GPU, and Mesa's software one
    private static long[] devices() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer num = stack.mallocInt(1);
            if (!EXTDeviceEnumeration.eglQueryDevicesEXT(null, num) || num.get(0) < 1) {
                return new long[0];
            }
            PointerBuffer list = stack.mallocPointer(num.get(0));
            if (!EXTDeviceEnumeration.eglQueryDevicesEXT(list, num)) {
                return new long[0];
            }
            long[] out = new long[num.get(0)];
            for (int i = 0; i < out.length; i++) {
                out[i] = list.get(i);
            }
            return out;
        }
    }

    @Override
    public String describe() {
        return "EGL " + platform + " | " + GlContext.glInfo();
    }

    @Override
    public void close() {
        EGL10.eglMakeCurrent(display, 0L, 0L, 0L);
        if (surface != 0) {
            EGL10.eglDestroySurface(display, surface);
        }
        EGL10.eglDestroyContext(display, context);
        // not GL.destroy(): it frees the function provider, which is EGL's own library, and unloading libEGL
        // while driver threads still hold thread-locals made the app crash on exit on glibc before 2.36
        GL.setCapabilities(null);
    }
}
