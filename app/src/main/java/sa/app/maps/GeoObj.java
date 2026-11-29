package sa.app.maps;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sa.core.coord.Utm;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;

/** Turns a georeferenced OBJ model, as Pix4D and ContextCapture export them, into a one-tile 3D Tiles tileset. */
final class GeoObj {

    /** Reads a file by its path relative to the model's folder, or returns null when it is missing. */
    interface Files {
        byte[] read(String path) throws IOException;
    }

    /** Where a model's coordinates sit on the earth, with the offset added to every vertex first. */
    sealed interface Georef {
        /** UTM easting, northing and height. */
        record Utm(int zone, boolean north, double dx, double dy, double dz) implements Georef {
        }

        /** East, north and up meters from a point on the ellipsoid. */
        record Enu(double lat, double lon, double dx, double dy, double dz) implements Georef {
        }

        /** Earth-centered meters. */
        record Ecef(double dx, double dy, double dz) implements Georef {
        }
    }

    /** A converted model: its GLB, the tileset that places it, and the point and radius it covers. */
    record Converted(byte[] glb, String tileset, GeoPoint center, double radius) {
    }

    private static final Pattern UTM_NAME = Pattern.compile("UTM[ _]zone[ _](\\d{1,2})\\s*([NS])", Pattern.CASE_INSENSITIVE);
    private static final Pattern UTM_EPSG = Pattern.compile("(?:EPSG\"?\\s*,\\s*\"?|EPSG:)(326|327|269)(\\d{2})\\b");
    private static final Pattern ENU = Pattern.compile("ENU:\\s*(-?[\\d.]+)\\s*,\\s*(-?[\\d.]+)");
    private static final Pattern TAG = Pattern.compile("<%s>\\s*([^<]*?)\\s*</%s>");
    private static final int FLOAT = 5126;
    private static final int UINT = 5125;

    private GeoObj() {
    }

    /** Finds a model's georeference from a metadata.xml, or from a .prj with an offset file beside the OBJ. */
    static Georef georef(Files f, String objPath) throws IOException {
        String dir = folder(objPath);
        String stem = objPath.substring(dir.length()).replaceFirst("(?i)\\.obj$", "");
        // ContextCapture puts metadata.xml beside the model or in a folder above it.
        for (String d = dir; ; d = parent(d)) {
            byte[] meta = f.read(d + "metadata.xml");
            if (meta != null) {
                return fromMetadata(new String(meta, StandardCharsets.UTF_8));
            }
            if (d.isEmpty()) {
                break;
            }
        }
        byte[] prj = first(f, dir + stem + ".prj", dir + stem + "_wkt.prj");
        byte[] offset = first(f, dir + stem + "_offset.xyz", dir + "offset.xyz", dir + stem + ".offset.xyz");
        if (prj == null) {
            throw new IOException("no georeference found; the model needs a .prj file and an offset file beside it,"
                + " or a metadata.xml");
        }
        double[] d = offset == null ? new double[3] : numbers(new String(offset, StandardCharsets.UTF_8));
        int[] zone = utmZone(new String(prj, StandardCharsets.UTF_8));
        return new Georef.Utm(zone[0], zone[1] == 1, d[0], d[1], d[2]);
    }

    private static Georef fromMetadata(String xml) throws IOException {
        String srs = tag(xml, "SRS");
        double[] origin = tag(xml, "SRSOrigin") == null ? new double[3] : numbers(tag(xml, "SRSOrigin"));
        if (srs == null) {
            throw new IOException("metadata.xml has no SRS");
        }
        Matcher enu = ENU.matcher(srs);
        if (enu.find()) {
            return new Georef.Enu(Double.parseDouble(enu.group(1)), Double.parseDouble(enu.group(2)), origin[0], origin[1],
                origin[2]);
        }
        if (srs.toUpperCase(Locale.ROOT).replace(" ", "").contains("EPSG:4978")) {
            return new Georef.Ecef(origin[0], origin[1], origin[2]);
        }
        int[] zone = utmZone(srs);
        return new Georef.Utm(zone[0], zone[1] == 1, origin[0], origin[1], origin[2]);
    }

    // The UTM zone and hemisphere, as 1 for north, that a WKT or EPSG code names.
    private static int[] utmZone(String text) throws IOException {
        Matcher m = UTM_EPSG.matcher(text);
        if (m.find()) {
            return new int[] {Integer.parseInt(m.group(2)), m.group(1).equals("327") ? 0 : 1};
        }
        Matcher n = UTM_NAME.matcher(text);
        if (n.find() && (text.contains("WGS") || text.contains("NAD83") || text.contains("NAD_1983"))) {
            return new int[] {Integer.parseInt(n.group(1)), n.group(2).equalsIgnoreCase("S") ? 0 : 1};
        }
        throw new IOException("the model's coordinate system is not UTM on WGS 84 or NAD83, ENU or earth-centered");
    }

    /** Converts the OBJ with its materials and textures into a GLB placed by the georeference. */
    static Converted convert(Files f, String objPath, Georef g) throws IOException {
        byte[] obj = f.read(objPath);
        if (obj == null) {
            throw new IOException("cannot read " + objPath);
        }
        String dir = folder(objPath);
        List<double[]> pos = new ArrayList<>();
        List<double[]> uv = new ArrayList<>();
        List<double[]> nrm = new ArrayList<>();
        Map<String, Material> materials = new LinkedHashMap<>();
        Map<String, List<int[]>> faces = new LinkedHashMap<>();
        String current = "";
        for (String raw : new String(obj, StandardCharsets.UTF_8).split("\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] t = line.split("\\s+");
            switch (t[0]) {
                case "v" -> pos.add(new double[] {d(t, 1), d(t, 2), d(t, 3)});
                case "vt" -> uv.add(new double[] {d(t, 1), t.length > 2 ? d(t, 2) : 0});
                case "vn" -> nrm.add(new double[] {d(t, 1), d(t, 2), d(t, 3)});
                case "usemtl" -> current = line.substring(6).strip();
                case "mtllib" -> {
                    byte[] mtl = f.read(dir + line.substring(6).strip());
                    if (mtl != null) {
                        materials.putAll(materials(new String(mtl, StandardCharsets.UTF_8)));
                    }
                }
                case "f" -> {
                    List<int[]> corners = new ArrayList<>();
                    for (int i = 1; i < t.length; i++) {
                        corners.add(corner(t[i], pos.size(), uv.size(), nrm.size()));
                    }
                    List<int[]> tris = faces.computeIfAbsent(current, k -> new ArrayList<>());
                    for (int i = 1; i + 1 < corners.size(); i++) {
                        tris.add(corners.get(0));
                        tris.add(corners.get(i));
                        tris.add(corners.get(i + 1));
                    }
                }
                default -> {
                    // Groups, objects and smoothing do not change the mesh.
                }
            }
        }
        if (pos.isEmpty() || faces.values().stream().allMatch(List::isEmpty)) {
            throw new IOException(objPath + " has no faces");
        }

        // Every vertex on the earth, then the model's frame at the middle of its base.
        double[][] ecef = new double[pos.size()][];
        double minLat = 90;
        double maxLat = -90;
        double minLon = 180;
        double maxLon = -180;
        double minH = Double.MAX_VALUE;
        for (int i = 0; i < pos.size(); i++) {
            ecef[i] = toEcef(g, pos.get(i));
            GeoPoint p = Ecef.toGeodetic(ecef[i]);
            minLat = Math.min(minLat, p.latitude());
            maxLat = Math.max(maxLat, p.latitude());
            minLon = Math.min(minLon, p.longitude());
            maxLon = Math.max(maxLon, p.longitude());
            minH = Math.min(minH, p.heightHae());
        }
        GeoPoint origin = new GeoPoint((minLat + maxLat) / 2, (minLon + maxLon) / 2, minH);
        double[] o = Ecef.fromGeodetic(origin);
        double[][] axes = enuAxes(origin.latitude(), origin.longitude());
        double[][] local = new double[pos.size()][];
        double[] lo = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] hi = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int i = 0; i < pos.size(); i++) {
            double[] v = {ecef[i][0] - o[0], ecef[i][1] - o[1], ecef[i][2] - o[2]};
            local[i] = new double[] {dot(axes[0], v), dot(axes[1], v), dot(axes[2], v)};
            for (int k = 0; k < 3; k++) {
                lo[k] = Math.min(lo[k], local[i][k]);
                hi[k] = Math.max(hi[k], local[i][k]);
            }
        }

        Glb glb = new Glb();
        JsonArray primitives = new JsonArray();
        Map<String, Integer> materialIndex = new HashMap<>();
        for (Map.Entry<String, List<int[]>> group : faces.entrySet()) {
            List<int[]> tris = group.getValue();
            if (tris.isEmpty()) {
                continue;
            }
            Map<String, Integer> index = new HashMap<>();
            List<int[]> verts = new ArrayList<>();
            int[] indices = new int[tris.size()];
            for (int i = 0; i < tris.size(); i++) {
                int[] c = tris.get(i);
                String key = c[0] + "/" + c[1] + "/" + c[2];
                Integer at = index.get(key);
                if (at == null) {
                    at = verts.size();
                    index.put(key, at);
                    verts.add(c);
                }
                indices[i] = at;
            }
            boolean hasUv = verts.stream().allMatch(c -> c[1] >= 0);
            boolean hasNormal = verts.stream().allMatch(c -> c[2] >= 0);
            float[] p = new float[verts.size() * 3];
            float[] n = hasNormal ? new float[verts.size() * 3] : null;
            float[] tc = hasUv ? new float[verts.size() * 2] : null;
            double[] pmin = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
            double[] pmax = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            for (int i = 0; i < verts.size(); i++) {
                int[] c = verts.get(i);
                double[] l = local[c[0]];
                // glTF is Y up, so east, up and south.
                double[] y = {l[0], l[2], -l[1]};
                for (int k = 0; k < 3; k++) {
                    p[i * 3 + k] = (float) y[k];
                    pmin[k] = Math.min(pmin[k], p[i * 3 + k]);
                    pmax[k] = Math.max(pmax[k], p[i * 3 + k]);
                }
                if (n != null) {
                    double[] v = nrm.get(c[2]);
                    double len = Math.max(1e-12, Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]));
                    n[i * 3] = (float) (v[0] / len);
                    n[i * 3 + 1] = (float) (v[2] / len);
                    n[i * 3 + 2] = (float) (-v[1] / len);
                }
                if (tc != null) {
                    double[] t = uv.get(c[1]);
                    tc[i * 2] = (float) t[0];
                    tc[i * 2 + 1] = (float) (1 - t[1]);
                }
            }
            JsonObject attributes = new JsonObject();
            attributes.addProperty("POSITION", glb.floats(p, 3, pmin, pmax));
            if (n != null) {
                attributes.addProperty("NORMAL", glb.floats(n, 3, null, null));
            }
            if (tc != null) {
                attributes.addProperty("TEXCOORD_0", glb.floats(tc, 2, null, null));
            }
            JsonObject prim = new JsonObject();
            prim.add("attributes", attributes);
            prim.addProperty("indices", glb.indices(indices));
            prim.addProperty("mode", 4);
            Material m = materials.getOrDefault(group.getKey(), new Material(new double[] {0.8, 0.8, 0.8, 1}, null));
            Integer mi = materialIndex.get(group.getKey());
            if (mi == null) {
                byte[] image = m.texture() == null || !hasUv ? null : f.read(dir + m.texture());
                mi = glb.material(m.color(), image);
                materialIndex.put(group.getKey(), mi);
            }
            prim.addProperty("material", mi);
            primitives.add(prim);
        }
        double radius = Math.sqrt(sq(hi[0] - lo[0]) + sq(hi[1] - lo[1]) + sq(hi[2] - lo[2])) / 2;
        return new Converted(glb.write(primitives), tileset(origin, axes, o, lo, hi), origin, radius);
    }

    // The point a vertex sits at in earth-centered meters.
    private static double[] toEcef(Georef g, double[] v) {
        return switch (g) {
            case Georef.Utm u -> Ecef.fromGeodetic(Utm.toGeodetic(new Utm.Coordinate(u.zone(), u.north(), v[0] + u.dx(),
                v[1] + u.dy())).withHeight(v[2] + u.dz()));
            case Georef.Enu e -> {
                double[] o = Ecef.fromGeodetic(e.lat(), e.lon(), 0);
                double[][] a = enuAxes(e.lat(), e.lon());
                double x = v[0] + e.dx();
                double y = v[1] + e.dy();
                double z = v[2] + e.dz();
                yield new double[] {o[0] + a[0][0] * x + a[1][0] * y + a[2][0] * z,
                    o[1] + a[0][1] * x + a[1][1] * y + a[2][1] * z, o[2] + a[0][2] * x + a[1][2] * y + a[2][2] * z};
            }
            case Georef.Ecef c -> new double[] {v[0] + c.dx(), v[1] + c.dy(), v[2] + c.dz()};
        };
    }

    /** East, north and up unit vectors in earth-centered coordinates at a point. */
    static double[][] enuAxes(double lat, double lon) {
        double p = Math.toRadians(lat);
        double l = Math.toRadians(lon);
        return new double[][] {{-Math.sin(l), Math.cos(l), 0},
            {-Math.sin(p) * Math.cos(l), -Math.sin(p) * Math.sin(l), Math.cos(p)},
            {Math.cos(p) * Math.cos(l), Math.cos(p) * Math.sin(l), Math.sin(p)}};
    }

    // A tileset with one tile holding the model, in an east, north, up frame at its base.
    private static String tileset(GeoPoint origin, double[][] axes, double[] o, double[] lo, double[] hi) {
        JsonArray transform = new JsonArray();
        for (double[] axis : axes) {
            for (double v : axis) {
                transform.add(v);
            }
            transform.add(0);
        }
        transform.add(o[0]);
        transform.add(o[1]);
        transform.add(o[2]);
        transform.add(1);
        JsonArray box = new JsonArray();
        for (int k = 0; k < 3; k++) {
            box.add((lo[k] + hi[k]) / 2);
        }
        for (int k = 0; k < 3; k++) {
            for (int j = 0; j < 3; j++) {
                box.add(j == k ? Math.max(0.01, (hi[k] - lo[k]) / 2) : 0);
            }
        }
        JsonObject bounds = new JsonObject();
        bounds.add("box", box);
        JsonObject content = new JsonObject();
        content.addProperty("uri", "model.glb");
        JsonObject root = new JsonObject();
        root.add("transform", transform);
        root.add("boundingVolume", bounds);
        root.addProperty("geometricError", 0);
        root.addProperty("refine", "ADD");
        root.add("content", content);
        JsonObject asset = new JsonObject();
        asset.addProperty("version", "1.1");
        JsonObject t = new JsonObject();
        t.add("asset", asset);
        t.addProperty("geometricError", Math.max(1, Math.sqrt(sq(hi[0] - lo[0]) + sq(hi[1] - lo[1]))));
        t.add("root", root);
        return t.toString();
    }

    // A material's color and texture file.
    private record Material(double[] color, String texture) {
    }

    private static Map<String, Material> materials(String mtl) {
        Map<String, Material> out = new LinkedHashMap<>();
        String name = null;
        double[] color = {0.8, 0.8, 0.8, 1};
        String texture = null;
        for (String raw : (mtl + "\nnewmtl").split("\n")) {
            String line = raw.strip();
            String[] t = line.split("\\s+");
            switch (t[0]) {
                case "newmtl" -> {
                    if (name != null) {
                        out.put(name, new Material(color, texture));
                    }
                    name = line.length() > 6 ? line.substring(6).strip() : null;
                    color = new double[] {0.8, 0.8, 0.8, 1};
                    texture = null;
                }
                case "Kd" -> color = new double[] {d(t, 1), d(t, 2), d(t, 3), color[3]};
                case "d" -> color[3] = d(t, 1);
                case "map_Kd" -> texture = t[t.length - 1];
                default -> {
                    // Other material settings have no glTF match here.
                }
            }
        }
        return out;
    }

    // A face corner as zero-based position, texture and normal indexes, with -1 where it has none.
    private static int[] corner(String token, int nPos, int nUv, int nNrm) {
        String[] p = token.split("/", -1);
        return new int[] {resolve(p[0], nPos), p.length > 1 ? resolve(p[1], nUv) : -1, p.length > 2 ? resolve(p[2], nNrm) : -1};
    }

    private static int resolve(String s, int count) {
        if (s.isEmpty()) {
            return -1;
        }
        int i = Integer.parseInt(s);
        return i < 0 ? count + i : i - 1;
    }

    private static double d(String[] t, int i) {
        return i < t.length ? Double.parseDouble(t[i]) : 0;
    }

    private static double[] numbers(String text) throws IOException {
        String[] p = text.strip().split("[\\s,;]+");
        if (p.length < 3) {
            throw new IOException("the model's offset needs three numbers");
        }
        try {
            return new double[] {Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2])};
        } catch (NumberFormatException e) {
            throw new IOException("the model's offset is not three numbers: " + text.strip(), e);
        }
    }

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile(String.format(TAG.pattern(), name, name)).matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    private static byte[] first(Files f, String... paths) throws IOException {
        for (String p : paths) {
            byte[] b = f.read(p);
            if (b != null) {
                return b;
            }
        }
        return null;
    }

    private static String folder(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash + 1);
    }

    private static String parent(String dir) {
        String d = dir.endsWith("/") ? dir.substring(0, dir.length() - 1) : dir;
        int slash = d.lastIndexOf('/');
        return slash < 0 ? "" : d.substring(0, slash + 1);
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double sq(double v) {
        return v * v;
    }

    // Builds the glTF JSON and binary buffer, then writes them as one GLB file.
    private static final class Glb {
        private final ByteArrayOutputStream bin = new ByteArrayOutputStream();
        private final JsonArray views = new JsonArray();
        private final JsonArray accessors = new JsonArray();
        private final JsonArray materials = new JsonArray();
        private final JsonArray textures = new JsonArray();
        private final JsonArray images = new JsonArray();

        private int view(byte[] data, Integer target) {
            while (bin.size() % 4 != 0) {
                bin.write(0);
            }
            JsonObject v = new JsonObject();
            v.addProperty("buffer", 0);
            v.addProperty("byteOffset", bin.size());
            v.addProperty("byteLength", data.length);
            if (target != null) {
                v.addProperty("target", target);
            }
            bin.writeBytes(data);
            views.add(v);
            return views.size() - 1;
        }

        int floats(float[] values, int size, double[] min, double[] max) {
            ByteBuffer b = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (float v : values) {
                b.putFloat(v);
            }
            JsonObject a = new JsonObject();
            a.addProperty("bufferView", view(b.array(), 34962));
            a.addProperty("componentType", FLOAT);
            a.addProperty("count", values.length / size);
            a.addProperty("type", size == 3 ? "VEC3" : "VEC2");
            if (min != null) {
                JsonArray lo = new JsonArray();
                JsonArray hi = new JsonArray();
                for (int k = 0; k < size; k++) {
                    lo.add(min[k]);
                    hi.add(max[k]);
                }
                a.add("min", lo);
                a.add("max", hi);
            }
            accessors.add(a);
            return accessors.size() - 1;
        }

        int indices(int[] values) {
            ByteBuffer b = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (int v : values) {
                b.putInt(v);
            }
            JsonObject a = new JsonObject();
            a.addProperty("bufferView", view(b.array(), 34963));
            a.addProperty("componentType", UINT);
            a.addProperty("count", values.length);
            a.addProperty("type", "SCALAR");
            accessors.add(a);
            return accessors.size() - 1;
        }

        int material(double[] color, byte[] image) {
            JsonObject pbr = new JsonObject();
            JsonArray factor = new JsonArray();
            for (double c : color) {
                factor.add(Math.max(0, Math.min(1, c)));
            }
            pbr.add("baseColorFactor", factor);
            pbr.addProperty("metallicFactor", 0);
            pbr.addProperty("roughnessFactor", 1);
            String type = image == null ? null : TileServer.imageType(image);
            if (type != null && (type.equals("image/png") || type.equals("image/jpeg"))) {
                JsonObject img = new JsonObject();
                img.addProperty("bufferView", view(image, null));
                img.addProperty("mimeType", type);
                images.add(img);
                JsonObject tex = new JsonObject();
                tex.addProperty("source", images.size() - 1);
                textures.add(tex);
                JsonObject info = new JsonObject();
                info.addProperty("index", textures.size() - 1);
                pbr.add("baseColorTexture", info);
                JsonArray white = new JsonArray();
                for (int k = 0; k < 3; k++) {
                    white.add(1);
                }
                white.add(color[3]);
                pbr.add("baseColorFactor", white);
            }
            JsonObject m = new JsonObject();
            m.add("pbrMetallicRoughness", pbr);
            m.addProperty("doubleSided", true);
            if (color[3] < 1) {
                m.addProperty("alphaMode", "BLEND");
            }
            materials.add(m);
            return materials.size() - 1;
        }

        byte[] write(JsonArray primitives) {
            JsonObject gltf = new JsonObject();
            JsonObject asset = new JsonObject();
            asset.addProperty("version", "2.0");
            gltf.add("asset", asset);
            gltf.addProperty("scene", 0);
            JsonArray nodes = new JsonArray();
            JsonObject node = new JsonObject();
            node.addProperty("mesh", 0);
            nodes.add(node);
            JsonObject scene = new JsonObject();
            JsonArray sceneNodes = new JsonArray();
            sceneNodes.add(0);
            scene.add("nodes", sceneNodes);
            JsonArray scenes = new JsonArray();
            scenes.add(scene);
            gltf.add("scenes", scenes);
            gltf.add("nodes", nodes);
            JsonObject mesh = new JsonObject();
            mesh.add("primitives", primitives);
            JsonArray meshes = new JsonArray();
            meshes.add(mesh);
            gltf.add("meshes", meshes);
            gltf.add("materials", materials);
            if (!images.isEmpty()) {
                gltf.add("textures", textures);
                gltf.add("images", images);
            }
            gltf.add("accessors", accessors);
            gltf.add("bufferViews", views);
            while (bin.size() % 4 != 0) {
                bin.write(0);
            }
            JsonObject buffer = new JsonObject();
            buffer.addProperty("byteLength", bin.size());
            JsonArray buffers = new JsonArray();
            buffers.add(buffer);
            gltf.add("buffers", buffers);
            byte[] json = gltf.toString().getBytes(StandardCharsets.UTF_8);
            int jsonLength = (json.length + 3) & ~3;
            byte[] data = bin.toByteArray();
            ByteBuffer out = ByteBuffer.allocate(12 + 8 + jsonLength + 8 + data.length).order(ByteOrder.LITTLE_ENDIAN);
            out.putInt(0x46546C67).putInt(2).putInt(out.capacity());
            out.putInt(jsonLength).putInt(0x4E4F534A).put(json);
            for (int i = json.length; i < jsonLength; i++) {
                out.put((byte) ' ');
            }
            out.putInt(data.length).putInt(0x004E4942).put(data);
            return out.array();
        }
    }
}
