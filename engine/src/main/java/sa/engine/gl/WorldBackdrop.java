package sa.engine.gl;

import static org.lwjgl.opengl.GL12C.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL11C.GL_LINEAR;
import static org.lwjgl.opengl.GL11C.GL_LINEAR_MIPMAP_LINEAR;
import static org.lwjgl.opengl.GL11C.GL_REPEAT;
import static org.lwjgl.opengl.GL11C.GL_RGB;
import static org.lwjgl.opengl.GL11C.GL_RGB8;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_S;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_T;
import static org.lwjgl.opengl.GL11C.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11C.glBindTexture;
import static org.lwjgl.opengl.GL11C.glDeleteTextures;
import static org.lwjgl.opengl.GL11C.glGenTextures;
import static org.lwjgl.opengl.GL11C.glTexImage2D;
import static org.lwjgl.opengl.GL11C.glTexParameteri;
import static org.lwjgl.opengl.GL30C.glGenerateMipmap;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** NASA Blue Marble image drawn wherever no imagery has loaded. */
final class WorldBackdrop implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WorldBackdrop.class);
    // Plate carree image, 2048 by 1024, north up.
    private static final String IMAGE = "blue-marble-2048.jpg";

    /** GL texture, or 0 when the image could not be read. */
    final int texture;

    WorldBackdrop() {
        texture = load();
    }

    private static int load() {
        BufferedImage img;
        try (InputStream in = WorldBackdrop.class.getResourceAsStream(IMAGE)) {
            img = in == null ? null : ImageIO.read(in);
        } catch (IOException e) {
            img = null;
        }
        if (img == null) {
            LOG.warn("the built-in world image {} could not be read; offline globes stay plain", IMAGE);
            return 0;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        // Row size is a multiple of the default unpack alignment.
        ByteBuffer rgb = MemoryUtil.memAlloc(w * h * 3);
        try {
            for (int p : argb) {
                rgb.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p);
            }
            rgb.flip();
            int tex = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB8, w, h, 0, GL_RGB, GL_UNSIGNED_BYTE, rgb);
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            Anisotropy.apply();
            // Longitude wraps and latitude clamps.
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glBindTexture(GL_TEXTURE_2D, 0);
            return tex;
        } finally {
            MemoryUtil.memFree(rgb);
        }
    }

    @Override
    public void close() {
        if (texture != 0) {
            glDeleteTextures(texture);
        }
    }
}
