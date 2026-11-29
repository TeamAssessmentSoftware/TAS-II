package sa.engine.gl;

import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.CGL;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;

/** Windowless CGL context for macOS. */
final class CglContext implements GlContext {

    // CGL pixel format attributes
    private static final int PFA_ACCELERATED = 73;
    private static final int PFA_ALLOW_OFFLINE = 96;
    private static final int PFA_COLOR_SIZE = 8;
    private static final int PFA_ALPHA_SIZE = 11;
    private static final int PFA_DEPTH_SIZE = 12;
    private static final int PFA_OPENGL_PROFILE = 99;
    private static final int PROFILE_GL4_CORE = 0x4100;

    private final long context;

    private CglContext(long context) {
        this.context = context;
    }

    static CglContext create() {
        // CGL's functions come from the OpenGL framework that GL.create loads.
        GL.create();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pix = stack.mallocPointer(1);
            int[] count = new int[1];
            int[] attribs = {
                PFA_OPENGL_PROFILE, PROFILE_GL4_CORE,
                PFA_COLOR_SIZE, 24, PFA_ALPHA_SIZE, 8, PFA_DEPTH_SIZE, 24,
                PFA_ACCELERATED, PFA_ALLOW_OFFLINE, 0,
            };
            int err = CGL.CGLChoosePixelFormat(attribs, pix, count);
            if (err != 0 || pix.get(0) == 0) {
                // Software renderer as a last resort.
                int[] soft = {PFA_OPENGL_PROFILE, PROFILE_GL4_CORE, PFA_COLOR_SIZE, 24, PFA_DEPTH_SIZE, 24, 0};
                err = CGL.CGLChoosePixelFormat(soft, pix, count);
                if (err != 0 || pix.get(0) == 0) {
                    throw new IllegalStateException("CGL: no 4.1 core pixel format (error " + err + ")");
                }
            }
            PointerBuffer ctx = stack.mallocPointer(1);
            err = CGL.CGLCreateContext(pix.get(0), 0L, ctx);
            CGL.CGLDestroyPixelFormat(pix.get(0));
            if (err != 0) {
                throw new IllegalStateException("CGL: create context failed (error " + err + ")");
            }
            if (CGL.CGLSetCurrentContext(ctx.get(0)) != 0) {
                CGL.CGLDestroyContext(ctx.get(0));
                throw new IllegalStateException("CGL: make current failed");
            }
            return new CglContext(ctx.get(0));
        }
    }

    @Override
    public String describe() {
        return "CGL | " + GlContext.glInfo();
    }

    @Override
    public void close() {
        CGL.CGLSetCurrentContext(0L);
        CGL.CGLDestroyContext(context);
        GL.destroy();
    }
}
