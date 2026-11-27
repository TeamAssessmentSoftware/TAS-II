package sa.engine.gl;

import static org.lwjgl.opengl.GL11C.GL_COLOR_BUFFER_BIT;
import static org.lwjgl.opengl.GL11C.GL_NEAREST;
import static org.lwjgl.opengl.GL11C.GL_PACK_ALIGNMENT;
import static org.lwjgl.opengl.GL11C.GL_RGBA8;
import static org.lwjgl.opengl.GL11C.glGetInteger;
import static org.lwjgl.opengl.GL11C.glPixelStorei;
import static org.lwjgl.opengl.GL11C.glReadPixels;
import static org.lwjgl.opengl.GL12C.GL_BGRA;
import static org.lwjgl.opengl.GL12C.GL_UNSIGNED_INT_8_8_8_8_REV;
import static org.lwjgl.opengl.GL30C.GL_COLOR_ATTACHMENT0;
import static org.lwjgl.opengl.GL30C.GL_DEPTH24_STENCIL8;
import static org.lwjgl.opengl.GL30C.GL_DEPTH_STENCIL_ATTACHMENT;
import static org.lwjgl.opengl.GL30C.GL_DRAW_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30C.GL_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30C.GL_FRAMEBUFFER_COMPLETE;
import static org.lwjgl.opengl.GL30C.GL_MAX_SAMPLES;
import static org.lwjgl.opengl.GL30C.GL_READ_FRAMEBUFFER;
import static org.lwjgl.opengl.GL30C.GL_RENDERBUFFER;
import static org.lwjgl.opengl.GL30C.glBindFramebuffer;
import static org.lwjgl.opengl.GL30C.glBindRenderbuffer;
import static org.lwjgl.opengl.GL30C.glBlitFramebuffer;
import static org.lwjgl.opengl.GL30C.glCheckFramebufferStatus;
import static org.lwjgl.opengl.GL30C.glDeleteFramebuffers;
import static org.lwjgl.opengl.GL30C.glDeleteRenderbuffers;
import static org.lwjgl.opengl.GL30C.glFramebufferRenderbuffer;
import static org.lwjgl.opengl.GL30C.glGenFramebuffers;
import static org.lwjgl.opengl.GL30C.glGenRenderbuffers;
import static org.lwjgl.opengl.GL30C.glRenderbufferStorageMultisample;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** A multisampled framebuffer for one globe, resolved and read back into an int ARGB array. */
final class RenderTarget implements AutoCloseable {

    private final int samples;
    private int width;
    private int height;
    private int msFbo;
    private int msColor;
    private int msDepth;
    private int resolveFbo;
    private int resolveColor;
    private ByteBuffer pixels;

    RenderTarget(int width, int height) {
        samples = Math.min(4, glGetInteger(GL_MAX_SAMPLES));
        allocate(Math.max(1, width), Math.max(1, height));
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    void resize(int w, int h) {
        if (w == width && h == height) {
            return;
        }
        release();
        allocate(Math.max(1, w), Math.max(1, h));
    }

    private void allocate(int w, int h) {
        width = w;
        height = h;
        msFbo = glGenFramebuffers();
        msColor = glGenRenderbuffers();
        msDepth = glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER, msColor);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_RGBA8, w, h);
        glBindRenderbuffer(GL_RENDERBUFFER, msDepth);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_DEPTH24_STENCIL8, w, h);
        glBindFramebuffer(GL_FRAMEBUFFER, msFbo);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, msColor);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, msDepth);
        check("multisample");

        resolveFbo = glGenFramebuffers();
        resolveColor = glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER, resolveColor);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, 0, GL_RGBA8, w, h);
        glBindFramebuffer(GL_FRAMEBUFFER, resolveFbo);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, resolveColor);
        check("resolve");
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
    }

    private void check(String which) {
        int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException(which + " framebuffer incomplete: 0x" + Integer.toHexString(status));
        }
    }

    void bindForDrawing() {
        glBindFramebuffer(GL_FRAMEBUFFER, msFbo);
    }

    /** Resolves the samples and copies the frame into dst, top row first. */
    void readInto(int[] dst) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, msFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo);
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, resolveFbo);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        pixels.clear();
        // BGRA with 8_8_8_8_REV lands as 0xAARRGGBB ints; the projection is flipped, so rows come top first
        glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, pixels);
        IntBuffer ints = pixels.asIntBuffer();
        ints.get(dst, 0, Math.min(dst.length, width * height));
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
    }

    private void release() {
        glDeleteFramebuffers(msFbo);
        glDeleteFramebuffers(resolveFbo);
        glDeleteRenderbuffers(msColor);
        glDeleteRenderbuffers(msDepth);
        glDeleteRenderbuffers(resolveColor);
    }

    @Override
    public void close() {
        release();
    }
}
