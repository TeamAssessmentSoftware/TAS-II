package sa.engine.gl;

import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11C.glGetFloat;
import static org.lwjgl.opengl.GL11C.glTexParameterf;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

/** Anisotropic filtering that keeps imagery sharp on a tilted globe, where the driver has it. */
final class Anisotropy {

    private static final int TEXTURE_MAX_ANISOTROPY = 0x84FE;
    private static final int MAX_TEXTURE_MAX_ANISOTROPY = 0x84FF;
    private static final float WANTED = 8f;
    // Render thread only.
    private static float level = -1;

    private Anisotropy() {
    }

    /** Sets anisotropy on the bound 2D texture, called on the render thread. */
    static void apply() {
        if (level < 0) {
            GLCapabilities caps = GL.getCapabilities();
            boolean supported = caps.OpenGL46 || caps.GL_ARB_texture_filter_anisotropic
                || caps.GL_EXT_texture_filter_anisotropic;
            level = supported ? Math.min(WANTED, glGetFloat(MAX_TEXTURE_MAX_ANISOTROPY)) : 0;
        }
        if (level > 1) {
            glTexParameterf(GL_TEXTURE_2D, TEXTURE_MAX_ANISOTROPY, level);
        }
    }
}
