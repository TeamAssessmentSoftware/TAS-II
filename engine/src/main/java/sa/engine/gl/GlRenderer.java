package sa.engine.gl;

import static org.lwjgl.opengl.GL11C.GL_COLOR_BUFFER_BIT;
import static org.lwjgl.opengl.GL11C.GL_CULL_FACE;
import static org.lwjgl.opengl.GL11C.GL_DEPTH_BUFFER_BIT;
import static org.lwjgl.opengl.GL11C.GL_DEPTH_TEST;
import static org.lwjgl.opengl.GL11C.GL_LEQUAL;
import static org.lwjgl.opengl.GL11C.GL_TEXTURE_2D;
import static org.lwjgl.opengl.GL11C.GL_TRIANGLES;
import static org.lwjgl.opengl.GL11C.GL_UNSIGNED_INT;
import static org.lwjgl.opengl.GL11C.glBindTexture;
import static org.lwjgl.opengl.GL11C.glClear;
import static org.lwjgl.opengl.GL11C.glClearColor;
import static org.lwjgl.opengl.GL11C.glDepthFunc;
import static org.lwjgl.opengl.GL11C.glDepthMask;
import static org.lwjgl.opengl.GL11C.glDisable;
import static org.lwjgl.opengl.GL11C.glDrawElements;
import static org.lwjgl.opengl.GL11C.glEnable;
import static org.lwjgl.opengl.GL11C.glViewport;
import static org.lwjgl.opengl.GL13C.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13C.glActiveTexture;
import static org.lwjgl.opengl.GL20C.glUniform1f;
import static org.lwjgl.opengl.GL20C.glUniform1i;
import static org.lwjgl.opengl.GL20C.glUniform3f;
import static org.lwjgl.opengl.GL20C.glUniform4f;
import static org.lwjgl.opengl.GL20C.glUniformMatrix3fv;
import static org.lwjgl.opengl.GL20C.glUniformMatrix4fv;
import static org.lwjgl.opengl.GL20C.glUseProgram;
import static org.lwjgl.opengl.GL30C.glBindVertexArray;

import java.util.List;
import org.joml.Matrix3d;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import sa.engine.Camera;

/** Draws selected tiles for one globe into its own target and reads the result back. */
public final class GlRenderer implements AutoCloseable {

    /** An overlay to drape, in draw order, with its opacity on this globe. */
    public record Layer(int overlayId, float opacity) {
    }

    private static final float[] SPACE = {0.043f, 0.051f, 0.067f};
    // globe colour where no imagery has arrived yet
    private static final float[] GROUND = {0.12f, 0.15f, 0.19f, 1f};

    private final GpuStore store;
    private final TileProgram program;
    private final WorldBackdrop world;
    private final float[] mat4 = new float[16];
    private final float[] mat3 = new float[9];

    public GlRenderer(GpuStore store) {
        this.store = store;
        this.program = new TileProgram();
        this.world = new WorldBackdrop();
    }

    public Object createTarget(int width, int height) {
        return new RenderTarget(width, height);
    }

    public void destroyTarget(Object target) {
        ((RenderTarget) target).close();
    }

    public void draw(Object targetHandle, Camera cam, List<long[]> tileLists, List<Layer> layers, int[] dst) {
        RenderTarget target = (RenderTarget) targetHandle;
        target.resize(cam.width(), cam.height());
        target.bindForDrawing();
        glViewport(0, 0, cam.width(), cam.height());
        glClearColor(SPACE[0], SPACE[1], SPACE[2], 1f);
        glDepthMask(true);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDisable(GL_CULL_FACE);
        glUseProgram(program.program);

        // flip y so the read back rows come out top first
        Matrix4d pv = cam.projection().scaleLocal(1, -1, 1).mul(cam.view());
        Matrix4d viewOnly = cam.view();
        glUniform1f(program.uFcoef, (float) (2.0 / (Math.log(cam.far() + 1.0) / Math.log(2))));
        double[] e = cam.eye();
        Vector3d sun = new Vector3d(e[0], e[1], e[2]).normalize();
        Vector3d sunView = viewOnly.transformDirection(new Vector3d(sun)).normalize();
        glUniform3f(program.uSun, (float) sunView.x, (float) sunView.y, (float) sunView.z);

        Matrix4d mvp = new Matrix4d();
        Matrix4d model = new Matrix4d();
        Matrix3d normal = new Matrix3d();
        glActiveTexture(GL_TEXTURE0 + TileProgram.WORLD_UNIT);
        glBindTexture(GL_TEXTURE_2D, world.texture);
        for (int list = 0; list < tileLists.size(); list++) {
            // GlobeEngine puts the base tileset, the ground itself, first; 3D layers after it never get the world image
            boolean ground = list == 0 && world.texture != 0;
            for (long id : tileLists.get(list)) {
                GpuStore.Tile tile = store.tile(id);
                if (tile == null) {
                    continue;
                }
                int used = bindLayers(tile, layers);
                for (GpuStore.Primitive p : tile.primitives) {
                    model.set(p.model);
                    pv.mul(model, mvp);
                    mvp.get(mat4);
                    glUniformMatrix4fv(program.uMvp, false, mat4);
                    model.get(mat4);
                    glUniformMatrix4fv(program.uModel, false, mat4);
                    new Matrix4d(viewOnly).mul(model).normal(normal);
                    normal.get(mat3);
                    glUniformMatrix3fv(program.uNormalMatrix, false, mat3);
                    boolean useWorld = ground && p.baseTexture == 0;
                    glUniform1i(program.uUseWorld, useWorld ? 1 : 0);
                    if (p.baseTexture != 0) {
                        glActiveTexture(GL_TEXTURE0 + TileProgram.MAX_LAYERS);
                        glBindTexture(GL_TEXTURE_2D, p.baseTexture);
                        glUniform1i(program.uHasBase, 1);
                        glUniform4f(program.uBaseColor, p.baseColor[0], p.baseColor[1], p.baseColor[2], 1f);
                    } else {
                        glUniform1i(program.uHasBase, 0);
                        if (used > 0 || !p.hasNormals) {
                            glUniform4f(program.uBaseColor, GROUND[0], GROUND[1], GROUND[2], 1f);
                        } else {
                            glUniform4f(program.uBaseColor, p.baseColor[0], p.baseColor[1], p.baseColor[2], 1f);
                        }
                    }
                    glUniform1i(program.uLit, !useWorld && p.hasNormals && used == 0 && p.baseTexture == 0 ? 1 : 0);
                    glBindVertexArray(p.vao);
                    glDrawElements(GL_TRIANGLES, p.indexCount, GL_UNSIGNED_INT, 0L);
                }
            }
        }
        glBindVertexArray(0);
        glUseProgram(0);
        target.readInto(dst);
    }

    private int bindLayers(GpuStore.Tile tile, List<Layer> layers) {
        int n = 0;
        for (Layer layer : layers) {
            if (n == TileProgram.MAX_LAYERS) {
                break;
            }
            GpuStore.Attachment a = tile.attachments.get(layer.overlayId());
            if (a == null || layer.opacity() <= 0f) {
                continue;
            }
            GpuStore.Raster r = store.raster(a.raster());
            if (r == null) {
                continue;
            }
            glActiveTexture(GL_TEXTURE0 + n);
            glBindTexture(GL_TEXTURE_2D, r.texture());
            glUniform4f(program.uTr[n], (float) a.tx(), (float) a.ty(), (float) a.sx(), (float) a.sy());
            glUniform1i(program.uSlot[n], a.slot());
            glUniform1f(program.uAlpha[n], layer.opacity());
            n++;
        }
        glUniform1i(program.uLayers, n);
        return n;
    }

    @Override
    public void close() {
        world.close();
        program.close();
    }
}
