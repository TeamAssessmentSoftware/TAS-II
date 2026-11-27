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

/**
 * Windows: WGL needs a device context, so this makes a hidden 1x1 window that is never shown,
 * then trades the legacy context for a 4.1 core one.
 */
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
            int format = GDI32.ChoosePixelFormat(null, hdc, pfd);
            if (format == 0 || !GDI32.SetPixelFormat(null, hdc, format, pfd)) {
                throw new IllegalStateException("WGL: no usable pixel format");
            }
            long legacy = WGL.wglCreateContext(null, hdc);
            if (legacy == 0 || !WGL.wglMakeCurrent(null, hdc, legacy)) {
                throw new IllegalStateException("WGL: legacy context failed");
            }
            GL.create();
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
