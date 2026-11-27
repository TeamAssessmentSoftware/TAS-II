package sa.engine.gl;

import static org.lwjgl.opengl.GL11C.GL_FLOAT;
import static org.lwjgl.opengl.GL11C.GL_LINEAR;
import static org.lwjgl.opengl.GL11C.GL_LINEAR_MIPMAP_LINEAR;
import static org.lwjgl.opengl.GL11C.GL_RGBA;
import static org.lwjgl.opengl.GL11C.GL_RGBA8;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MAG_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_MIN_FILTER;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_S;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_WRAP_T;
import static org.lwjgl.opengl.GL11C.GL_UNPACK_ALIGNMENT;
import static org.lwjgl.opengl.GL11C.GL_UNSIGNED_BYTE;
import static org.lwjgl.opengl.GL11C.glBindTexture;
import static org.lwjgl.opengl.GL11C.glDeleteTextures;
import static org.lwjgl.opengl.GL11C.glGenTextures;
import static org.lwjgl.opengl.GL11C.glPixelStorei;
import static org.lwjgl.opengl.GL11C.glTexParameteri;
import static org.lwjgl.opengl.GL11C.nglTexImage2D;
import static org.lwjgl.opengl.GL12C.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL15C.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15C.GL_ELEMENT_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15C.GL_STATIC_DRAW;
import static org.lwjgl.opengl.GL15C.glBindBuffer;
import static org.lwjgl.opengl.GL15C.glDeleteBuffers;
import static org.lwjgl.opengl.GL15C.glGenBuffers;
import static org.lwjgl.opengl.GL15C.nglBufferData;
import static org.lwjgl.opengl.GL20C.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20C.glVertexAttribPointer;
import static org.lwjgl.opengl.GL30C.glBindVertexArray;
import static org.lwjgl.opengl.GL30C.glDeleteVertexArrays;
import static org.lwjgl.opengl.GL30C.glGenVertexArrays;
import static org.lwjgl.opengl.GL30C.glGenerateMipmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import sa.engine.cesium.NativePrimitive;
import sa.engine.cesium.TileEvents;

/** GPU copies of every tile and raster Cesium has loaded. Lives on the render thread. */
public final class GpuStore implements TileEvents {

    /** One overlay raster draped on a tile: which uv set, which texture, and the uv transform. */
    public record Attachment(int slot, long raster, double tx, double ty, double sx, double sy) {
    }

    public static final class Primitive {
        final int vao;
        final int[] buffers;
        final int indexCount;
        final double[] model;
        final int baseTexture;
        final float[] baseColor;
        final boolean hasNormals;
        final boolean[] hasOverlayUv;

        Primitive(int vao, int[] buffers, int indexCount, double[] model, int baseTexture, float[] baseColor,
                  boolean hasNormals, boolean[] hasOverlayUv) {
            this.vao = vao;
            this.buffers = buffers;
            this.indexCount = indexCount;
            this.model = model;
            this.baseTexture = baseTexture;
            this.baseColor = baseColor;
            this.hasNormals = hasNormals;
            this.hasOverlayUv = hasOverlayUv;
        }
    }

    public static final class Tile {
        final List<Primitive> primitives;
        // keyed by overlay id
        final Map<Integer, Attachment> attachments = new HashMap<>();

        Tile(List<Primitive> primitives) {
            this.primitives = primitives;
        }
    }

    record Raster(int texture, int overlayId) {
    }

    private final Map<Long, Tile> tiles = new HashMap<>();
    private final Map<Long, Raster> rasters = new HashMap<>();

    public Tile tile(long id) {
        return tiles.get(id);
    }

    Raster raster(long id) {
        return rasters.get(id);
    }

    public int tileCount() {
        return tiles.size();
    }

    /** One line for the debug log: tiles, rasters, and attachments per overlay id. */
    public String stats() {
        Map<Integer, Integer> perOverlay = new java.util.TreeMap<>();
        for (Tile t : tiles.values()) {
            t.attachments.keySet().forEach(id -> perOverlay.merge(id, 1, Integer::sum));
        }
        return "tiles=" + tiles.size() + " rasters=" + rasters.size() + " attached=" + perOverlay;
    }

    @Override
    public void tileReady(long id, List<NativePrimitive> prims) {
        List<Primitive> out = new ArrayList<>(prims.size());
        for (NativePrimitive p : prims) {
            if (p.vertexCount() <= 0 || p.indexCount() <= 0) {
                continue;
            }
            out.add(upload(p));
        }
        tiles.put(id, new Tile(out));
    }

    private Primitive upload(NativePrimitive p) {
        int vao = glGenVertexArrays();
        glBindVertexArray(vao);
        List<Integer> bufs = new ArrayList<>();
        long n = p.vertexCount();
        bufs.add(attrib(0, 3, p.positions(), n * 12));
        if (p.normals() != 0) {
            bufs.add(attrib(1, 3, p.normals(), n * 12));
        }
        boolean[] hasUv = new boolean[4];
        for (int i = 0; i < 4; i++) {
            if (p.overlayUv()[i] != 0) {
                bufs.add(attrib(2 + i, 2, p.overlayUv()[i], n * 8));
                hasUv[i] = true;
            }
        }
        int baseTex = 0;
        if (p.baseUv() != 0 && p.basePixels() != 0) {
            bufs.add(attrib(6, 2, p.baseUv(), n * 8));
            baseTex = texture(p.baseWidth(), p.baseHeight(), p.basePixels(), true);
        }
        int ibo = glGenBuffers();
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibo);
        nglBufferData(GL_ELEMENT_ARRAY_BUFFER, p.indexCount() * 4L, p.indices(), GL_STATIC_DRAW);
        bufs.add(ibo);
        glBindVertexArray(0);
        int[] arr = bufs.stream().mapToInt(Integer::intValue).toArray();
        return new Primitive(vao, arr, p.indexCount(), p.model(), baseTex, p.baseColor(), p.normals() != 0, hasUv);
    }

    private int attrib(int location, int size, long address, long bytes) {
        int vbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        nglBufferData(GL_ARRAY_BUFFER, bytes, address, GL_STATIC_DRAW);
        glEnableVertexAttribArray(location);
        glVertexAttribPointer(location, size, GL_FLOAT, false, 0, 0L);
        return vbo;
    }

    private int texture(int w, int h, long pixels, boolean repeat) {
        int tex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        nglTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        int wrap = repeat ? org.lwjgl.opengl.GL11C.GL_REPEAT : GL_CLAMP_TO_EDGE;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
        return tex;
    }

    @Override
    public void tileFree(long id) {
        Tile t = tiles.remove(id);
        if (t == null) {
            return;
        }
        for (Primitive p : t.primitives) {
            glDeleteVertexArrays(p.vao);
            glDeleteBuffers(p.buffers);
            if (p.baseTexture != 0) {
                glDeleteTextures(p.baseTexture);
            }
        }
    }

    @Override
    public void rasterReady(long id, int overlayId, int width, int height, long pixels) {
        if (width <= 0 || height <= 0 || pixels == 0) {
            return;
        }
        rasters.put(id, new Raster(texture(width, height, pixels, false), overlayId));
    }

    @Override
    public void rasterFree(long id) {
        Raster r = rasters.remove(id);
        if (r != null) {
            glDeleteTextures(r.texture());
        }
    }

    @Override
    public void rasterAttach(long tile, int slot, long raster, int overlayId, double tx, double ty, double sx,
                             double sy) {
        Tile t = tiles.get(tile);
        if (t != null) {
            t.attachments.put(overlayId, new Attachment(slot, raster, tx, ty, sx, sy));
        }
    }

    @Override
    public void rasterDetach(long tile, int slot, long raster) {
        Tile t = tiles.get(tile);
        if (t != null) {
            t.attachments.values().removeIf(a -> a.raster() == raster && a.slot() == slot);
        }
    }

    /** Drops everything, for shutdown; the context must still be current. */
    public void clear() {
        for (Long id : new ArrayList<>(tiles.keySet())) {
            tileFree(id);
        }
        for (Long id : new ArrayList<>(rasters.keySet())) {
            rasterFree(id);
        }
    }
}
