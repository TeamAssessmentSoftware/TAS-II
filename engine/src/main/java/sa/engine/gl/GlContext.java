package sa.engine.gl;

import java.util.Locale;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.Configuration;

/**
 * An OpenGL 4.1 core context with no window, current on the thread that made it.
 * Drawing goes into framebuffers the renderer owns.
 */
public interface GlContext extends AutoCloseable {

    @Override
    void close();

    String describe();

    static GlContext createOffscreen() {
        // we choose the function provider ourselves, per platform
        Configuration.OPENGL_EXPLICIT_INIT.set(true);
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        GlContext ctx;
        if (os.contains("win")) {
            ctx = WglContext.create();
        } else if (os.contains("mac")) {
            ctx = CglContext.create();
        } else {
            ctx = EglContext.create();
        }
        try {
            GL.createCapabilities(true);
            int major = GL11C.glGetInteger(org.lwjgl.opengl.GL30C.GL_MAJOR_VERSION);
            int minor = GL11C.glGetInteger(org.lwjgl.opengl.GL30C.GL_MINOR_VERSION);
            if (major < 4 || (major == 4 && minor < 1)) {
                throw new IllegalStateException("need OpenGL 4.1 core, got " + major + "." + minor);
            }
        } catch (RuntimeException e) {
            ctx.close();
            throw e;
        }
        return ctx;
    }

    static String glInfo() {
        return GL11C.glGetString(GL11C.GL_RENDERER) + " | " + GL11C.glGetString(GL11C.GL_VERSION);
    }
}
