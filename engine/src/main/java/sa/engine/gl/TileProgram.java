package sa.engine.gl;

import static org.lwjgl.opengl.GL20C.GL_COMPILE_STATUS;
import static org.lwjgl.opengl.GL20C.GL_FRAGMENT_SHADER;
import static org.lwjgl.opengl.GL20C.GL_LINK_STATUS;
import static org.lwjgl.opengl.GL20C.GL_VERTEX_SHADER;
import static org.lwjgl.opengl.GL20C.glAttachShader;
import static org.lwjgl.opengl.GL20C.glCompileShader;
import static org.lwjgl.opengl.GL20C.glCreateProgram;
import static org.lwjgl.opengl.GL20C.glCreateShader;
import static org.lwjgl.opengl.GL20C.glDeleteProgram;
import static org.lwjgl.opengl.GL20C.glDeleteShader;
import static org.lwjgl.opengl.GL20C.glGetProgramInfoLog;
import static org.lwjgl.opengl.GL20C.glGetProgrami;
import static org.lwjgl.opengl.GL20C.glGetShaderInfoLog;
import static org.lwjgl.opengl.GL20C.glGetShaderi;
import static org.lwjgl.opengl.GL20C.glGetUniformLocation;
import static org.lwjgl.opengl.GL20C.glLinkProgram;
import static org.lwjgl.opengl.GL20C.glShaderSource;
import static org.lwjgl.opengl.GL20C.glUniform1i;
import static org.lwjgl.opengl.GL20C.glUseProgram;

/**
 * The one program tiles draw with: base colour or the built-in world image, up to four draped rasters,
 * optional light, log depth.
 */
final class TileProgram implements AutoCloseable {

    static final int MAX_LAYERS = 4;
    // texture unit of the built-in world image: after the four layers and the base texture
    static final int WORLD_UNIT = MAX_LAYERS + 1;

    private static final String VERTEX = """
        #version 410 core
        layout(location = 0) in vec3 a_pos;
        layout(location = 1) in vec3 a_normal;
        layout(location = 2) in vec2 a_uv0;
        layout(location = 3) in vec2 a_uv1;
        layout(location = 4) in vec2 a_uv2;
        layout(location = 5) in vec2 a_uv3;
        layout(location = 6) in vec2 a_buv;
        uniform mat4 u_mvp;
        uniform mat4 u_model;
        uniform mat3 u_normalMatrix;
        out vec3 v_ecef;
        out vec2 v_uv0;
        out vec2 v_uv1;
        out vec2 v_uv2;
        out vec2 v_uv3;
        out vec2 v_buv;
        out vec3 v_normal;
        out float v_logz;
        void main() {
            gl_Position = u_mvp * vec4(a_pos, 1.0);
            v_ecef = (u_model * vec4(a_pos, 1.0)).xyz;
            v_uv0 = a_uv0;
            v_uv1 = a_uv1;
            v_uv2 = a_uv2;
            v_uv3 = a_uv3;
            v_buv = a_buv;
            v_normal = u_normalMatrix * a_normal;
            v_logz = 1.0 + gl_Position.w;
        }
        """;

    // raster rows run north first while overlay uvs grow northward, hence 1 - v
    private static final String FRAGMENT = """
        #version 410 core
        in vec3 v_ecef;
        in vec2 v_uv0;
        in vec2 v_uv1;
        in vec2 v_uv2;
        in vec2 v_uv3;
        in vec2 v_buv;
        in vec3 v_normal;
        in float v_logz;
        uniform sampler2D u_tex0;
        uniform sampler2D u_tex1;
        uniform sampler2D u_tex2;
        uniform sampler2D u_tex3;
        uniform sampler2D u_base;
        uniform sampler2D u_world;
        uniform int u_useWorld;
        uniform vec4 u_tr[4];
        uniform int u_slot[4];
        uniform float u_alpha[4];
        uniform int u_layers;
        uniform int u_hasBase;
        uniform vec4 u_baseColor;
        uniform int u_lit;
        uniform vec3 u_sun;
        uniform float u_fcoef;
        out vec4 o_color;

        vec2 slotUv(int s) {
            if (s == 0) return v_uv0;
            if (s == 1) return v_uv1;
            if (s == 2) return v_uv2;
            return v_uv3;
        }

        vec4 layer(int i, vec2 uv) {
            vec2 st = vec2(uv.x, 1.0 - uv.y);
            if (i == 0) return texture(u_tex0, st);
            if (i == 1) return texture(u_tex1, st);
            if (i == 2) return texture(u_tex2, st);
            return texture(u_tex3, st);
        }

        // the built-in world image at this point of the ground: longitude across, latitude down from the north
        vec3 world() {
            const float PI = 3.14159265358979;
            float lon = atan(v_ecef.y, v_ecef.x);
            // geodetic latitude of a point on the WGS84 surface; 1 - e^2 = 0.99330562
            float lat = atan(v_ecef.z, 0.99330562 * length(v_ecef.xy));
            float t = 0.5 - lat / PI;
            // the mip level comes from the gradient of a second longitude with its seam at Greenwich wherever the
            // first jumps at the antimeridian, or a line of blur shows there; the lookup itself always uses the first
            float a = lon / (2.0 * PI) + 0.5;
            float b = fract(a + 0.5) - 0.5;
            vec2 da = vec2(dFdx(a), dFdy(a));
            vec2 db = vec2(dFdx(b), dFdy(b));
            vec2 ds = dot(da, da) <= dot(db, db) ? da : db;
            return textureGrad(u_world, vec2(a, t), vec2(ds.x, dFdx(t)), vec2(ds.y, dFdy(t))).rgb;
        }

        void main() {
            vec4 c = u_baseColor;
            if (u_useWorld == 1) {
                c = vec4(world(), 1.0);
            } else if (u_hasBase == 1) {
                c *= texture(u_base, v_buv);
            }
            for (int i = 0; i < 4; i++) {
                if (i >= u_layers) break;
                vec2 uv = slotUv(u_slot[i]) * u_tr[i].zw + u_tr[i].xy;
                vec4 t = layer(i, uv);
                c.rgb = mix(c.rgb, t.rgb, t.a * u_alpha[i]);
            }
            if (u_lit == 1) {
                float l = 0.35 + 0.65 * max(dot(normalize(v_normal), u_sun), 0.0);
                c.rgb *= l;
            }
            o_color = vec4(c.rgb, 1.0);
            gl_FragDepth = log2(v_logz) * u_fcoef * 0.5;
        }
        """;

    final int program;
    final int uMvp;
    final int uModel;
    final int uUseWorld;
    final int uNormalMatrix;
    final int[] uTr = new int[MAX_LAYERS];
    final int[] uSlot = new int[MAX_LAYERS];
    final int[] uAlpha = new int[MAX_LAYERS];
    final int uLayers;
    final int uHasBase;
    final int uBaseColor;
    final int uLit;
    final int uSun;
    final int uFcoef;

    TileProgram() {
        int vs = compile(GL_VERTEX_SHADER, VERTEX);
        int fs = compile(GL_FRAGMENT_SHADER, FRAGMENT);
        program = glCreateProgram();
        glAttachShader(program, vs);
        glAttachShader(program, fs);
        glLinkProgram(program);
        glDeleteShader(vs);
        glDeleteShader(fs);
        if (glGetProgrami(program, GL_LINK_STATUS) == 0) {
            String log = glGetProgramInfoLog(program);
            glDeleteProgram(program);
            throw new IllegalStateException("tile program link failed: " + log);
        }
        uMvp = glGetUniformLocation(program, "u_mvp");
        uModel = glGetUniformLocation(program, "u_model");
        uUseWorld = glGetUniformLocation(program, "u_useWorld");
        uNormalMatrix = glGetUniformLocation(program, "u_normalMatrix");
        for (int i = 0; i < MAX_LAYERS; i++) {
            uTr[i] = glGetUniformLocation(program, "u_tr[" + i + "]");
            uSlot[i] = glGetUniformLocation(program, "u_slot[" + i + "]");
            uAlpha[i] = glGetUniformLocation(program, "u_alpha[" + i + "]");
        }
        uLayers = glGetUniformLocation(program, "u_layers");
        uHasBase = glGetUniformLocation(program, "u_hasBase");
        uBaseColor = glGetUniformLocation(program, "u_baseColor");
        uLit = glGetUniformLocation(program, "u_lit");
        uSun = glGetUniformLocation(program, "u_sun");
        uFcoef = glGetUniformLocation(program, "u_fcoef");
        glUseProgram(program);
        for (int i = 0; i < MAX_LAYERS; i++) {
            glUniform1i(glGetUniformLocation(program, "u_tex" + i), i);
        }
        glUniform1i(glGetUniformLocation(program, "u_base"), MAX_LAYERS);
        glUniform1i(glGetUniformLocation(program, "u_world"), WORLD_UNIT);
        glUseProgram(0);
    }

    private static int compile(int type, String src) {
        int s = glCreateShader(type);
        glShaderSource(s, src);
        glCompileShader(s);
        if (glGetShaderi(s, GL_COMPILE_STATUS) == 0) {
            String log = glGetShaderInfoLog(s);
            glDeleteShader(s);
            throw new IllegalStateException("shader compile failed: " + log);
        }
        return s;
    }

    @Override
    public void close() {
        glDeleteProgram(program);
    }
}
