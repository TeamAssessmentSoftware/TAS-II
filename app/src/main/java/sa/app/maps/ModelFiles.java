package sa.app.maps;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import sa.app.AppContext;
import sa.app.Product;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.TilesetSource;

/** Loads 3D models from files, as 3D Tiles tilesets or georeferenced OBJ models, for Maps ▸ Load Model Files. */
public final class ModelFiles {

    public static final String SAVED = "model.files";
    // The most OBJ files one model folder or zip may hold.
    private static final int MAX_TILES = 2000;

    /** A model ready to serve: its name, its files, the tileset inside them, where it is and how big. */
    record Model(String name, TileServer.Files files, String tileset, GeoPoint center, double radius, AutoCloseable open) {
    }

    private record Loaded(Path source, String filesId, Model model) {
    }

    private static final Map<MapLayers.Layer, Loaded> LOADED = new LinkedHashMap<>();
    private static boolean watching;
    private static int serial;

    private ModelFiles() {
    }

    /** Asks for models, loads each as a 3D layer and flies to the first. */
    public static void load(Component parent, AppContext app) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load Model Files");
        fc.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        fc.setMultiSelectionEnabled(true);
        fc.setFileFilter(new FileNameExtensionFilter("3D Tiles or georeferenced OBJ (.zip, tileset.json, .obj, or a"
            + " folder)", "zip", "json", "obj"));
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        List<Path> picked = new ArrayList<>();
        for (File f : fc.getSelectedFiles()) {
            picked.add(f.toPath());
        }
        openAll(app, picked, true);
    }

    /** Loads the models saved from earlier runs. */
    public static void restore(AppContext app) {
        List<Path> sources = new ArrayList<>();
        for (String line : app.settings.get(SAVED, "").split("\n")) {
            if (!line.isBlank()) {
                sources.add(Path.of(line.strip()));
            }
        }
        if (!sources.isEmpty()) {
            openAll(app, sources, false);
        }
    }

    private static void openAll(AppContext app, List<Path> sources, boolean fly) {
        if (app.tiles == null) {
            app.notify("Models need the local tile server, which did not start");
            return;
        }
        watch(app);
        Thread.ofVirtual().name("model-open").start(() -> {
            Map<Path, Model> opened = new LinkedHashMap<>();
            List<String> failed = new ArrayList<>();
            for (Path p : sources) {
                try {
                    opened.put(p, open(p, Product.cacheDir().resolve("models")));
                } catch (IOException | RuntimeException e) {
                    failed.add(p.getFileName() + ": " + e.getMessage());
                }
            }
            SwingUtilities.invokeLater(() -> {
                for (Map.Entry<Path, Model> e : opened.entrySet()) {
                    Model m = e.getValue();
                    String id = "mdl" + (++serial);
                    String base = app.tiles.registerFiles(id, m.files());
                    MapLayers.Layer layer = app.layers.addCustomTileset(new TilesetSource.Url(m.name(), base + m.tileset(),
                        Map.of()));
                    if (layer == null) {
                        app.tiles.unregisterFiles(id);
                        close(m);
                        continue;
                    }
                    layer.setBounds(box(m));
                    LOADED.put(layer, new Loaded(e.getKey(), id, m));
                }
                save(app);
                if (fly && !opened.isEmpty() && app.activeGlobe() != null) {
                    app.activeGlobe().flyToArea(box(opened.values().iterator().next()));
                }
                if (fly || !failed.isEmpty()) {
                    app.notify((opened.isEmpty() ? "" : "Loaded " + String.join(", ", opened.values().stream()
                        .map(Model::name).toList())) + (failed.isEmpty() ? "" : (opened.isEmpty() ? "" : "; ")
                        + "could not load " + String.join(", ", failed)));
                }
            });
        });
    }

    // Forgets models whose layer was deleted in the Maps pane.
    private static void watch(AppContext app) {
        if (watching) {
            return;
        }
        watching = true;
        app.layers.addListener(() -> SwingUtilities.invokeLater(() -> {
            List<MapLayers.Layer> now = app.layers.layers();
            boolean changed = false;
            for (Iterator<Map.Entry<MapLayers.Layer, Loaded>> it = LOADED.entrySet().iterator(); it.hasNext();) {
                Map.Entry<MapLayers.Layer, Loaded> e = it.next();
                if (!now.contains(e.getKey())) {
                    app.tiles.unregisterFiles(e.getValue().filesId());
                    close(e.getValue().model());
                    it.remove();
                    changed = true;
                }
            }
            if (changed) {
                save(app);
            }
        }));
    }

    private static void save(AppContext app) {
        app.settings.set(SAVED, String.join("\n", LOADED.values().stream().map(l -> l.source().toString()).toList()));
    }

    private static void close(Model m) {
        if (m.open() != null) {
            try {
                m.open().close();
            } catch (Exception e) {
                // Closing anyway.
            }
        }
    }

    /** Opens a tileset, a folder or zip holding one, or a georeferenced OBJ, converting OBJ models once into a cache. */
    static Model open(Path source, Path cache) throws IOException {
        String name = source.getFileName().toString();
        String lower = name.toLowerCase(Locale.ROOT);
        if (Files.isDirectory(source)) {
            Path tileset = find(source, "tileset.json");
            if (tileset != null) {
                return tiles(name, folder(tileset.getParent()), "tileset.json", null);
            }
            List<Path> objs = all(source, ".obj");
            if (objs.isEmpty()) {
                throw new IOException("the folder has no tileset.json or .obj model");
            }
            return objs(name, objs, folder(source), objs.stream().map(o -> source.relativize(o).toString()
                .replace(File.separatorChar, '/')).toList(), cache);
        }
        if (lower.endsWith(".zip")) {
            ZipFile zip = new ZipFile(source.toFile());
            try {
                String tileset = shortest(zip, "tileset.json");
                if (tileset != null) {
                    String prefix = tileset.substring(0, tileset.length() - "tileset.json".length());
                    return tiles(name, zipped(zip, prefix), "tileset.json", zip);
                }
                List<String> objs = zip.stream().map(ZipEntry::getName).filter(n -> n.toLowerCase(Locale.ROOT)
                    .endsWith(".obj")).filter(n -> !n.startsWith("__MACOSX/")).sorted().limit(MAX_TILES).toList();
                if (objs.isEmpty()) {
                    throw new IOException("the zip has no tileset.json or .obj model");
                }
                Model m = objs(name, List.of(source), zipped(zip, ""), objs, cache);
                zip.close();
                return m;
            } catch (IOException | RuntimeException e) {
                zip.close();
                throw e;
            }
        }
        if (lower.endsWith(".json")) {
            return tiles(name, folder(source.toAbsolutePath().getParent()), name, null);
        }
        if (lower.endsWith(".obj")) {
            Path dir = source.toAbsolutePath().getParent();
            return objs(name, List.of(source), folder(dir), List.of(name), cache);
        }
        throw new IOException("not a 3D Tiles tileset or an OBJ model");
    }

    // A 3D Tiles tileset as it is, placed by its root bounding volume.
    private static Model tiles(String name, TileServer.Files files, String tileset, AutoCloseable open)
        throws IOException {
        byte[] json = files.read(tileset);
        if (json == null) {
            throw new IOException("cannot read " + tileset);
        }
        JsonObject t;
        try {
            t = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("the tileset is not valid JSON");
        }
        double[] where = place(t);
        return new Model(name, files, tileset, GeoPoint.of(where[0], where[1]), where[2], open);
    }

    // Georeferenced OBJ models, one tile each, converted into a cached tileset once, or again when their files change.
    private static Model objs(String name, List<Path> keyFiles, TileServer.Files files, List<String> objPaths, Path cache)
        throws IOException {
        Path out = cache.resolve(key(keyFiles));
        Path tileset = out.resolve("tileset.json");
        if (!Files.isRegularFile(tileset)) {
            Files.createDirectories(out);
            if (objPaths.size() == 1) {
                GeoObj.Converted c = GeoObj.convert(files, objPaths.get(0), GeoObj.georef(files, objPaths.get(0)));
                Files.write(out.resolve("model.glb"), c.glb());
                Files.writeString(tileset, c.tileset());
            } else {
                Files.writeString(tileset, tiled(files, objPaths, out));
            }
        }
        return tiles(name, folder(out), "tileset.json", null);
    }

    // Converts each OBJ into its own tile and joins them under one root, as ContextCapture's tiled exports need.
    private static String tiled(TileServer.Files files, List<String> objPaths, Path out) throws IOException {
        JsonArray children = new JsonArray();
        List<double[]> centers = new ArrayList<>();
        List<Double> radii = new ArrayList<>();
        for (int i = 0; i < objPaths.size(); i++) {
            String obj = objPaths.get(i);
            GeoObj.Converted c = GeoObj.convert(files, obj, GeoObj.georef(files, obj));
            String uri = "tile_" + i + ".glb";
            Files.write(out.resolve(uri), c.glb());
            JsonObject child = JsonParser.parseString(c.tileset()).getAsJsonObject().getAsJsonObject("root");
            child.getAsJsonObject("content").addProperty("uri", uri);
            children.add(child);
            centers.add(Ecef.fromGeodetic(c.center()));
            radii.add(c.radius());
        }
        double[] mid = new double[3];
        for (double[] c : centers) {
            for (int k = 0; k < 3; k++) {
                mid[k] += c[k] / centers.size();
            }
        }
        double reach = 0;
        for (int i = 0; i < centers.size(); i++) {
            double[] c = centers.get(i);
            reach = Math.max(reach, Math.sqrt(Math.pow(c[0] - mid[0], 2) + Math.pow(c[1] - mid[1], 2)
                + Math.pow(c[2] - mid[2], 2)) + radii.get(i) * 2);
        }
        JsonArray sphere = new JsonArray();
        sphere.add(mid[0]);
        sphere.add(mid[1]);
        sphere.add(mid[2]);
        sphere.add(reach);
        JsonObject volume = new JsonObject();
        volume.add("sphere", sphere);
        JsonObject root = new JsonObject();
        root.add("boundingVolume", volume);
        root.addProperty("geometricError", Math.max(10, reach));
        root.addProperty("refine", "ADD");
        root.add("children", children);
        JsonObject asset = new JsonObject();
        asset.addProperty("version", "1.1");
        JsonObject t = new JsonObject();
        t.add("asset", asset);
        t.addProperty("geometricError", Math.max(10, reach) * 2);
        t.add("root", root);
        return t.toString();
    }

    /** The latitude, longitude and radius in meters of a tileset's root bounding volume. */
    static double[] place(JsonObject tileset) throws IOException {
        JsonObject root = tileset.getAsJsonObject("root");
        JsonObject volume = root == null ? null : root.getAsJsonObject("boundingVolume");
        if (volume == null) {
            throw new IOException("the tileset has no root bounding volume");
        }
        double[] m = identity();
        if (root.has("transform")) {
            JsonArray t = root.getAsJsonArray("transform");
            for (int i = 0; i < 16; i++) {
                m[i] = t.get(i).getAsDouble();
            }
        }
        if (volume.has("region")) {
            JsonArray r = volume.getAsJsonArray("region");
            double w = r.get(0).getAsDouble();
            double s = r.get(1).getAsDouble();
            double e = r.get(2).getAsDouble();
            double n = r.get(3).getAsDouble();
            double lat = Math.toDegrees((s + n) / 2);
            double across = Math.max((n - s) * 6_371_000, (e - w) * 6_371_000 * Math.cos((s + n) / 2));
            return new double[] {lat, Math.toDegrees((w + e) / 2), Math.max(10, across / 2)};
        }
        double[] c;
        double radius;
        if (volume.has("box")) {
            JsonArray b = volume.getAsJsonArray("box");
            c = new double[] {b.get(0).getAsDouble(), b.get(1).getAsDouble(), b.get(2).getAsDouble()};
            radius = 0;
            for (int k = 0; k < 3; k++) {
                radius += Math.sqrt(Math.pow(b.get(3 + 3 * k).getAsDouble(), 2) + Math.pow(b.get(4 + 3 * k).getAsDouble(), 2)
                    + Math.pow(b.get(5 + 3 * k).getAsDouble(), 2));
            }
        } else if (volume.has("sphere")) {
            JsonArray s = volume.getAsJsonArray("sphere");
            c = new double[] {s.get(0).getAsDouble(), s.get(1).getAsDouble(), s.get(2).getAsDouble()};
            radius = s.get(3).getAsDouble();
        } else {
            throw new IOException("the tileset's root bounding volume is not a region, box or sphere");
        }
        double[] e = {m[0] * c[0] + m[4] * c[1] + m[8] * c[2] + m[12], m[1] * c[0] + m[5] * c[1] + m[9] * c[2] + m[13],
            m[2] * c[0] + m[6] * c[1] + m[10] * c[2] + m[14]};
        if (Math.sqrt(e[0] * e[0] + e[1] * e[1] + e[2] * e[2]) < 1_000_000) {
            throw new IOException("the tileset is not placed on the earth");
        }
        GeoPoint p = Ecef.toGeodetic(e);
        return new double[] {p.latitude(), p.longitude(), Math.max(10, radius)};
    }

    private static double[] identity() {
        return new double[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    }

    // West, south, east and north of a model's area.
    private static double[] box(Model m) {
        double dLat = m.radius() / 111_320.0;
        double dLon = m.radius() / (111_320.0 * Math.max(0.05, Math.cos(Math.toRadians(m.center().latitude()))));
        return new double[] {m.center().longitude() - dLon, m.center().latitude() - dLat, m.center().longitude() + dLon,
            m.center().latitude() + dLat};
    }

    // Reads files under a folder, never outside it.
    private static TileServer.Files folder(Path root) {
        Path base = root.toAbsolutePath().normalize();
        return p -> {
            Path f = base.resolve(p).normalize();
            return f.startsWith(base) && Files.isRegularFile(f) ? Files.readAllBytes(f) : null;
        };
    }

    // Reads files under a folder inside a zip, never outside it.
    private static TileServer.Files zipped(ZipFile zip, String prefix) {
        return p -> {
            String joined = Path.of("/" + prefix + p).normalize().toString().replace(File.separatorChar, '/');
            if (!joined.startsWith("/" + prefix)) {
                return null;
            }
            ZipEntry e = zip.getEntry(joined.substring(1));
            if (e == null || e.isDirectory()) {
                return null;
            }
            try (InputStream in = zip.getInputStream(e)) {
                return in.readAllBytes();
            }
        };
    }

    // The entry with the shortest path whose name ends as given.
    private static String shortest(ZipFile zip, String ending) {
        return zip.stream().map(ZipEntry::getName).filter(n -> n.toLowerCase(Locale.ROOT).endsWith(ending))
            .filter(n -> !n.startsWith("__MACOSX/")).min(Comparator.comparingInt(String::length)).orElse(null);
    }

    // Every file under a folder whose name ends as given, in path order.
    private static List<Path> all(Path dir, String ending) throws IOException {
        try (Stream<Path> walk = Files.walk(dir, 8)) {
            return walk.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)
                .endsWith(ending)).sorted().limit(MAX_TILES).toList();
        }
    }

    // The file with the shortest path under a folder whose name ends as given.
    private static Path find(Path dir, String ending) throws IOException {
        try (Stream<Path> walk = Files.walk(dir, 5)) {
            return walk.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)
                .endsWith(ending)).min(Comparator.comparingInt(p -> p.toString().length())).orElse(null);
        }
    }

    // A cache folder name for model files that changes when any of them does.
    private static String key(List<Path> sources) throws IOException {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Path source : sources) {
                sha.update(source.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8));
                sha.update(Long.toString(Files.size(source)).getBytes(StandardCharsets.UTF_8));
                sha.update(Long.toString(Files.getLastModifiedTime(source).toMillis()).getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(sha.digest(), 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
