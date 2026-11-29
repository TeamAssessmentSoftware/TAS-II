package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks georeferenced OBJ models land where PROJ puts their vertices, with their texture and triangles. */
class GeoObjTest {

    private static final Path DIR = Path.of("src/test/resources/model");

    // Reads files under a model's folder by relative path.
    private static TileServer.Files folder(Path root) {
        return p -> {
            Path f = root.resolve(p).normalize();
            return f.startsWith(root) && Files.isRegularFile(f) ? Files.readAllBytes(f) : null;
        };
    }

    @Test
    void verticesLandWherePROJPutsThem() throws IOException {
        JsonObject v = JsonParser.parseString(Files.readString(DIR.resolve("model.json"))).getAsJsonObject();
        for (JsonElement el : v.getAsJsonArray("models")) {
            JsonObject m = el.getAsJsonObject();
            String obj = m.get("obj").getAsString();
            Path root = DIR.resolve(obj.substring(0, obj.indexOf('/')));
            String rel = obj.substring(obj.indexOf('/') + 1);
            TileServer.Files files = folder(root);
            GeoObj.Converted c = GeoObj.convert(files, rel, GeoObj.georef(files, rel));

            ByteBuffer glb = ByteBuffer.wrap(c.glb()).order(ByteOrder.LITTLE_ENDIAN);
            assertThat(glb.getInt(0)).as("glTF magic").isEqualTo(0x46546C67);
            assertThat(glb.getInt(8)).as("length").isEqualTo(c.glb().length);
            int jsonLength = glb.getInt(12);
            JsonObject gltf = JsonParser.parseString(new String(c.glb(), 20, jsonLength, StandardCharsets.UTF_8))
                .getAsJsonObject();
            int binStart = 20 + jsonLength + 8;
            assertThat(gltf.getAsJsonArray("images")).hasSize(1);
            assertThat(gltf.getAsJsonArray("images").get(0).getAsJsonObject().get("mimeType").getAsString())
                .isEqualTo("image/png");
            JsonObject prim = gltf.getAsJsonArray("meshes").get(0).getAsJsonObject().getAsJsonArray("primitives").get(0)
                .getAsJsonObject();
            JsonArray accessors = gltf.getAsJsonArray("accessors");
            assertThat(accessors.get(prim.get("indices").getAsInt()).getAsJsonObject().get("count").getAsInt())
                .isEqualTo(v.get("triangles").getAsInt() * 3);
            float[] pos = floats(c.glb(), binStart, gltf, prim.getAsJsonObject("attributes").get("POSITION").getAsInt());

            JsonArray t = JsonParser.parseString(c.tileset()).getAsJsonObject().getAsJsonObject("root")
                .getAsJsonArray("transform");
            double[] m4 = new double[16];
            for (int i = 0; i < 16; i++) {
                m4[i] = t.get(i).getAsDouble();
            }
            List<double[]> want = new ArrayList<>();
            m.getAsJsonArray("ecef").forEach(p -> want.add(new double[] {p.getAsJsonArray().get(0).getAsDouble(),
                p.getAsJsonArray().get(1).getAsDouble(), p.getAsJsonArray().get(2).getAsDouble()}));
            boolean[] matched = new boolean[want.size()];
            for (int i = 0; i < pos.length / 3; i++) {
                // Back from glTF's Y up to the tile's east, north and up, then through the tile's frame.
                double e = pos[i * 3];
                double n = -pos[i * 3 + 2];
                double u = pos[i * 3 + 1];
                double[] got = {m4[0] * e + m4[4] * n + m4[8] * u + m4[12], m4[1] * e + m4[5] * n + m4[9] * u + m4[13],
                    m4[2] * e + m4[6] * n + m4[10] * u + m4[14]};
                int best = -1;
                double bestD = Double.MAX_VALUE;
                for (int k = 0; k < want.size(); k++) {
                    double d = Math.sqrt(Math.pow(got[0] - want.get(k)[0], 2) + Math.pow(got[1] - want.get(k)[1], 2)
                        + Math.pow(got[2] - want.get(k)[2], 2));
                    if (d < bestD) {
                        bestD = d;
                        best = k;
                    }
                }
                assertThat(bestD).as(obj + " vertex " + i + " is within a centimeter of PROJ's").isLessThan(0.01);
                matched[best] = true;
            }
            for (boolean b : matched) {
                assertThat(b).as(obj + " every corner is in the model").isTrue();
            }
            assertThat(c.radius()).isBetween(25.0, 35.0);
        }
    }

    private static float[] floats(byte[] glb, int binStart, JsonObject gltf, int accessor) {
        JsonObject a = gltf.getAsJsonArray("accessors").get(accessor).getAsJsonObject();
        JsonObject view = gltf.getAsJsonArray("bufferViews").get(a.get("bufferView").getAsInt()).getAsJsonObject();
        int count = a.get("count").getAsInt() * 3;
        ByteBuffer b = ByteBuffer.wrap(glb, binStart + view.get("byteOffset").getAsInt(), count * 4)
            .order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[count];
        for (int i = 0; i < count; i++) {
            out[i] = b.getFloat();
        }
        return out;
    }

    @Test
    void aModelWithoutAGeoreferenceIsRefused() {
        TileServer.Files bare = p -> p.equals("box.obj") ? "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n"
            .getBytes(StandardCharsets.UTF_8) : null;
        assertThatThrownBy(() -> GeoObj.georef(bare, "box.obj")).hasMessageContaining("no georeference");
        TileServer.Files lambert = p -> switch (p) {
            case "box.obj" -> "v 0 0 0\n".getBytes(StandardCharsets.UTF_8);
            case "box.prj" -> "PROJCS[\"RGF93 / Lambert-93\",GEOGCS[\"RGF93\"]]".getBytes(StandardCharsets.UTF_8);
            default -> null;
        };
        assertThatThrownBy(() -> GeoObj.georef(lambert, "box.obj")).hasMessageContaining("not UTM");
    }
}
