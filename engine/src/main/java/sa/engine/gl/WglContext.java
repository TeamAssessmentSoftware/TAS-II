package sa.engine.gl;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.WGL;
import org.lwjgl.opengl.WGLARBCreateContext;
import org.lwjgl.opengl.WGLARBCreateContextProfile;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.windows.GDI32;
import org.lwjgl.system.windows.PIXELFORMATDESCRIPTOR;
import org.lwjgl.system.windows.User32;
import org.lwjgl.system.windows.WNDCLASSEX;
import org.lwjgl.system.windows.WinBase;
import org.lwjgl.system.windows.WindowProc;

/** Windowless WGL context made through a hidden 1x1 window. */
final class WglContext implements GlContext {

    private static final String CLASS_NAME = "sa_offscreen_gl";

    private final long hwnd;
    private final long hdc;
    private final long hglrc;
    private final long instance;
    private final WindowProc proc;

    private WglContext(long hwnd, long hdc, long hglrc, long instance, WindowProc proc) {
        this.hwnd = hwnd;
        this.hdc = hdc;
        this.hglrc = hglrc;
        this.instance = instance;
        this.proc = proc;
    }

    // Uses the bundled Mesa software renderer when the system OpenGL cannot make a 4.1 core context.
    static void chooseLibrary() {
        String dir = System.getProperty("sa.native.dir");
        if (dir == null || Boolean.getBoolean("sa.gl.probe")) {
            return;
        }
        java.nio.file.Path mesa = java.nio.file.Path.of(dir, "mesa", "opengl32.dll");
        java.nio.file.Path gallium = mesa.resolveSibling("libgallium_wgl.dll");
        if (!java.nio.file.Files.isRegularFile(mesa) || !java.nio.file.Files.isRegularFile(gallium)) {
            return;
        }
        if (Boolean.getBoolean("sa.gl.software") || !systemWorks()) {
            if (System.getenv("GALLIUM_DRIVER") == null) {
                // Mesa's llvmpipe draws on the CPU, so it works where Direct3D is missing or broken.
                putEnv("GALLIUM_DRIVER", "llvmpipe");
            }
            // Mesa's opengl32 imports libgallium_wgl, which Windows only finds by name once it is loaded.
            System.load(gallium.toString());
            org.lwjgl.system.Configuration.OPENGL_LIBRARY_NAME.set(mesa.toString());
        }
    }

    // Sets a variable in the C runtime's environment, where Mesa reads its options.
    private static void putEnv(String name, String value) {
        long ucrt = WinBase.GetModuleHandle(null, "ucrtbase.dll");
        if (ucrt == 0) {
            ucrt = WinBase.LoadLibrary(null, "ucrtbase.dll");
        }
        long putenv = ucrt == 0 ? 0 : WinBase.GetProcAddress(null, ucrt, "_putenv_s");
        if (putenv != 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                org.lwjgl.system.JNI.callPPI(org.lwjgl.system.MemoryUtil.memAddress(stack.ASCII(name)),
                    org.lwjgl.system.MemoryUtil.memAddress(stack.ASCII(value)), putenv);
            }
        }
    }

    // Tries the system OpenGL in a child JVM, so a driver that cannot do 4.1 never loads into this process.
    private static boolean systemWorks() {
        java.nio.file.Path exe = java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java.exe");
        ProcessBuilder pb = new ProcessBuilder(exe.toString(), "--enable-native-access=ALL-UNNAMED",
            "-Dsa.gl.probe=true", "-cp", System.getProperty("java.class.path"), GlProbe.class.getName());
        pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        try {
            Process p = pb.start();
            if (!p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return false;
            }
            return p.exitValue() == 0;
        } catch (java.io.IOException e) {
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }

    static WglContext create() {
        long instance = WinBase.GetModuleHandle(null, (CharSequence) null);
        WindowProc proc = WindowProc.create(User32::DefWindowProc);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            WNDCLASSEX wc = WNDCLASSEX.calloc(stack)
                .cbSize(WNDCLASSEX.SIZEOF)
                .style(User32.CS_OWNDC)
                .lpfnWndProc(proc)
                .hInstance(instance)
                .lpszClassName(stack.UTF16(CLASS_NAME));
            User32.RegisterClassEx(null, wc);
            long hwnd = User32.CreateWindowEx(null, 0, CLASS_NAME, "", User32.WS_OVERLAPPEDWINDOW,
                0, 0, 1, 1, 0L, 0L, instance, 0L);
            if (hwnd == 0) {
                proc.free();
                throw new IllegalStateException("WGL: could not create the hidden window");
            }
            long hdc = User32.GetDC(hwnd);
            PIXELFORMATDESCRIPTOR pfd = PIXELFORMATDESCRIPTOR.calloc(stack)
                .nSize((short) PIXELFORMATDESCRIPTOR.SIZEOF)
                .nVersion((short) 1)
                .dwFlags(GDI32.PFD_DRAW_TO_WINDOW | GDI32.PFD_SUPPORT_OPENGL | GDI32.PFD_DOUBLEBUFFER)
                .iPixelType(GDI32.PFD_TYPE_RGBA)
                .cColorBits((byte) 32)
                .cAlphaBits((byte) 8)
                .cDepthBits((byte) 24);
            // WGL's functions come from the opengl32 library that GL.create loads.
            GL.create();
            // A private opengl32 such as Mesa's sets its own pixel formats, since GDI32 only reaches the system one.
            boolean own = org.lwjgl.system.Configuration.OPENGL_LIBRARY_NAME.get() != null;
            long choose = own ? GL.getFunctionProvider().getFunctionAddress("wglChoosePixelFormat") : 0;
            long set = own ? GL.getFunctionProvider().getFunctionAddress("wglSetPixelFormat") : 0;
            int format = choose != 0 ? org.lwjgl.system.JNI.callPPI(hdc, pfd.address(), choose)
                : GDI32.ChoosePixelFormat(null, hdc, pfd);
            boolean formatSet = format != 0 && (set != 0
                ? org.lwjgl.system.JNI.callPPI(hdc, format, pfd.address(), set) != 0
                : GDI32.SetPixelFormat(null, hdc, format, pfd));
            if (!formatSet) {
                throw new IllegalStateException("WGL: no usable pixel format");
            }
            long legacy = WGL.wglCreateContext(null, hdc);
            if (legacy == 0 || !WGL.wglMakeCurrent(null, hdc, legacy)) {
                throw new IllegalStateException("WGL: legacy context failed");
            }
            GL.createCapabilitiesWGL();
            long core = WGLARBCreateContext.wglCreateContextAttribsARB(hdc, 0L, stack.ints(
                WGLARBCreateContext.WGL_CONTEXT_MAJOR_VERSION_ARB, 4,
                WGLARBCreateContext.WGL_CONTEXT_MINOR_VERSION_ARB, 1,
                WGLARBCreateContextProfile.WGL_CONTEXT_PROFILE_MASK_ARB,
                WGLARBCreateContextProfile.WGL_CONTEXT_CORE_PROFILE_BIT_ARB,
                0));
            WGL.wglMakeCurrent(null, 0L, 0L);
            WGL.wglDeleteContext(null, legacy);
            if (core == 0 || !WGL.wglMakeCurrent(null, hdc, core)) {
                throw new IllegalStateException("WGL: no 4.1 core context");
            }
            return new WglContext(hwnd, hdc, core, instance, proc);
        }
    }

    @Override
    public String describe() {
        return "WGL | " + GlContext.glInfo();
    }

    @Override
    public void close() {
        WGL.wglMakeCurrent(null, 0L, 0L);
        WGL.wglDeleteContext(null, hglrc);
        User32.ReleaseDC(hwnd, hdc);
        User32.DestroyWindow(null, hwnd);
        User32.UnregisterClass(null, CLASS_NAME, instance);
        proc.free();
        GL.destroy();
    }
}
