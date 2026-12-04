package sa.app.maps;

import java.awt.Component;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.plugins.tiff.TIFFDirectory;
import javax.imageio.plugins.tiff.TIFFField;
import javax.imageio.stream.ImageInputStream;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import sa.app.AppContext;
import sa.core.coord.Utm;

/** Imagery files the user loads, GeoTIFF, MBTiles and GeoPackage, shown as map layers through the tile server. */
public final class ImageryFiles {

    public static final String SAVED = "imagery.files";
    private static final double MERCATOR_RADIUS = 6378137.0;
    private static final double WORLD_METERS = 2 * Math.PI * MERCATOR_RADIUS;

    /** A file read as map tiles, with its zoom range and its extent in degrees. */
    public interface Source extends TileServer.Source, AutoCloseable {
        String name();

        int minZoom();

        int maxZoom();

        double[] bounds();

        @Override
        void close();
    }

    private record Loaded(Path file, String tileId, Source source) {
    }

    // Each loaded file by the map layer that shows it.
    private static final Map<MapLayers.Layer, Loaded> LOADED = new LinkedHashMap<>();
    private static boolean watching;

    private ImageryFiles() {
    }

    /** Asks for imagery files, adds each as a map layer and flies to the first. */
    public static void load(Component parent, AppContext app) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load Imagery Files");
        fc.setMultiSelectionEnabled(true);
        fc.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        fc.setFileFilter(new FileNameExtensionFilter("GeoTIFF, MBTiles or GeoPackage (.tif, .mbtiles, .gpkg), or a folder",
            "tif", "tiff", "mbtiles", "gpkg", "jp2"));
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        List<Path> files = new ArrayList<>();
        for (File f : fc.getSelectedFiles()) {
            if (f.isDirectory()) {
                try (java.util.stream.Stream<Path> s = java.nio.file.Files.list(f.toPath())) {
                    s.filter(p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT)
                        .matches(".*\\.(tif|tiff|mbtiles|gpkg|jp2)")).sorted().forEach(files::add);
                } catch (IOException e) {
                    app.notify("Cannot read the folder " + f.getName() + ": " + e.getMessage());
                }
            } else {
                files.add(f.toPath());
            }
        }
        if (files.isEmpty()) {
            app.notify("No imagery files there");
            return;
        }
        openAll(app, files, true);
    }

    /** Loads the imagery files saved from earlier runs. */
    public static void restore(AppContext app) {
        List<Path> files = new ArrayList<>();
        for (String line : app.settings.get(SAVED, "").split("\n")) {
            if (!line.isBlank()) {
                files.add(Path.of(line.strip()));
            }
        }
        if (!files.isEmpty()) {
            openAll(app, files, false);
        }
    }

    private static void openAll(AppContext app, List<Path> files, boolean fly) {
        if (app.tiles == null) {
            app.notify("Imagery files need the local tile server, which did not start");
            return;
        }
        watch(app);
        Thread.ofVirtual().name("imagery-open").start(() -> {
            List<Source> opened = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            for (Path f : files) {
                try {
                    opened.add(open(f));
                } catch (IOException | RuntimeException e) {
                    failed.add(f.getFileName() + ": " + e.getMessage());
                }
            }
            SwingUtilities.invokeLater(() -> {
                for (int i = 0; i < opened.size(); i++) {
                    Source s = opened.get(i);
                    String id = "img" + Integer.toHexString(System.identityHashCode(s));
                    String url = app.tiles.register(id, s);
                    MapLayers.Layer layer = app.layers.addCustom(new sa.engine.ImagerySource.UrlTemplate(s.name(), url,
                        Map.of(), s.minZoom(), s.maxZoom(), 256, false, "", 0));
                    if (layer != null) {
                        layer.setBounds(s.bounds());
                        LOADED.put(layer, new Loaded(pathOf(s, files, i), id, s));
                    }
                }
                save(app);
                if (fly && !opened.isEmpty() && app.activeGlobe() != null) {
                    app.activeGlobe().flyToArea(opened.get(0).bounds());
                }
                if (fly || !failed.isEmpty()) {
                    app.notify((opened.isEmpty() ? "" : "Loaded " + String.join(", ", opened.stream()
                        .map(Source::name).toList())) + (failed.isEmpty() ? "" : (opened.isEmpty() ? "" : "; ")
                        + "could not load " + String.join(", ", failed)));
                }
            });
        });
    }

    // The file each opened source came from, matched by name since failures leave gaps in the list.
    private static Path pathOf(Source s, List<Path> files, int index) {
        return files.stream().filter(f -> f.getFileName().toString().equals(s.name())).findFirst()
            .orElse(files.get(Math.min(index, files.size() - 1)));
    }

    // Forgets files whose layer was deleted in the Maps pane.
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
                    app.tiles.unregister(e.getValue().tileId());
                    e.getValue().source().close();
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
        app.settings.set(SAVED, String.join("\n", LOADED.values().stream().map(l -> l.file().toString()).toList()));
    }

    /** Opens an imagery file by its type. */
    public static Source open(Path file) throws IOException {
        String n = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (n.endsWith(".tif") || n.endsWith(".tiff")) {
            return new GeoTiff(file);
        }
        if (n.endsWith(".mbtiles")) {
            SqliteTiles t = new SqliteTiles(file, false);
            if (!t.encoding().isEmpty()) {
                t.close();
                throw new IOException("it holds terrain heights; load it with Load Elevation Files");
            }
            return t;
        }
        if (n.endsWith(".gpkg")) {
            return new SqliteTiles(file, true);
        }
        if (n.endsWith(".jp2")) {
            throw new IOException("JPEG 2000 is not supported yet; convert it to GeoTIFF");
        }
        throw new IOException("not a GeoTIFF, MBTiles or GeoPackage file");
    }

    /** Opens an MBTiles file of Terrarium terrain heights, as Map Set Builder saves them. */
    public static SqliteTiles openHeights(Path file) throws IOException {
        SqliteTiles t = new SqliteTiles(file, false);
        if (!"terrarium".equals(t.encoding())) {
            t.close();
            throw new IOException("it does not hold Terrarium terrain heights");
        }
        return t;
    }

    /** Adds imagery files as map layers in place of any already loaded from them, and flies to the first when asked. */
    public static void connect(AppContext app, List<Path> files, boolean fly) {
        for (Map.Entry<MapLayers.Layer, Loaded> e : new ArrayList<>(LOADED.entrySet())) {
            if (files.contains(e.getValue().file()) && app.layers.layers().contains(e.getKey())) {
                app.layers.remove(e.getKey());
            }
        }
        openAll(app, files, fly);
    }

    static double mercatorY(double lat) {
        return Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2)) * MERCATOR_RADIUS;
    }

    static double mercatorLat(double y) {
        return Math.toDegrees(2 * Math.atan(Math.exp(y / MERCATOR_RADIUS)) - Math.PI / 2);
    }

    /** A GeoTIFF in WGS 84, Web Mercator or WGS 84 UTM, cut into Web Mercator tiles on request. */
    static final class GeoTiff implements Source {
        private final Path file;
        private final ImageInputStream stream;
        private final ImageReader reader;
        private final int width;
        private final int height;
        // Pixel corner to map coordinates: x = a * col + b * row + c, y = d * col + e * row + f.
        private final double a;
        private final double b;
        private final double c;
        private final double d;
        private final double e;
        private final double f;
        private final int epsg;
        private final double[] bounds;
        private final int maxZoom;
        // The full image and its reduced resolution copies, finest first.
        private final List<int[]> levels = new ArrayList<>();
        private final double noData;

        GeoTiff(Path file) throws IOException {
            this.file = file;
            stream = ImageIO.createImageInputStream(file.toFile());
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (stream == null || !readers.hasNext()) {
                throw new IOException("not a readable TIFF");
            }
            reader = readers.next();
            reader.setInput(stream, false, false);
            width = reader.getWidth(0);
            height = reader.getHeight(0);
            levels.add(new int[] {0, width, height});
            for (int i = 1; i < reader.getNumImages(true); i++) {
                TIFFField sub = TIFFDirectory.createFromMetadata(reader.getImageMetadata(i)).getTIFFField(254);
                int kind = sub == null ? 0 : sub.getAsInt(0);
                if ((kind & 1) == 1 && (kind & 4) == 0 && reader.getWidth(i) < width) {
                    levels.add(new int[] {i, reader.getWidth(i), reader.getHeight(i)});
                }
            }
            levels.sort(java.util.Comparator.comparingInt((int[] l) -> l[1]).reversed());
            noData = noData(file);
            IIOMetadata meta = reader.getImageMetadata(0);
            TIFFDirectory dir = TIFFDirectory.createFromMetadata(meta);
            int[] keys = shorts(dir.getTIFFField(34735));
            int model = key(keys, 1024);
            int projected = key(keys, 3072);
            int geographic = key(keys, 2048);
            boolean pointPixels = key(keys, 1025) == 2;
            epsg = model == 2 || (projected <= 0 && geographic > 0) ? 4326 : projected;
            if (epsg != 4326 && epsg != 3857 && epsg != 900913 && epsg != 3785 && !isUtm(epsg)) {
                throw new IOException("map projection EPSG:" + epsg + " is not supported; use WGS 84, Web Mercator or UTM");
            }
            TIFFField transform = dir.getTIFFField(34264);
            TIFFField tie = dir.getTIFFField(33922);
            TIFFField scale = dir.getTIFFField(33550);
            double shift = pointPixels ? -0.5 : 0;
            if (transform != null && transform.getCount() >= 16) {
                a = transform.getAsDouble(0);
                b = transform.getAsDouble(1);
                d = transform.getAsDouble(4);
                e = transform.getAsDouble(5);
                c = transform.getAsDouble(3) + shift * (a + b);
                f = transform.getAsDouble(7) + shift * (d + e);
            } else if (tie != null && scale != null) {
                a = scale.getAsDouble(0);
                b = 0;
                d = 0;
                e = -scale.getAsDouble(1);
                c = tie.getAsDouble(3) - (tie.getAsDouble(0) - shift) * a;
                f = tie.getAsDouble(4) - (tie.getAsDouble(1) - shift) * e;
            } else {
                throw new IOException("the TIFF has no GeoTIFF georeferencing");
            }
            double[] lat = new double[4];
            double[] lon = new double[4];
            int k = 0;
            for (int[] p : new int[][] {{0, 0}, {width, 0}, {0, height}, {width, height}}) {
                double[] ll = toLatLon(a * p[0] + b * p[1] + c, d * p[0] + e * p[1] + f);
                lat[k] = ll[0];
                lon[k++] = ll[1];
            }
            bounds = new double[] {min(lon), min(lat), max(lon), max(lat)};
            double middle = Math.cos(Math.toRadians((bounds[1] + bounds[3]) / 2));
            // Pixel size as Web Mercator meters, which the tile zoom levels are counted in.
            double meters = epsg == 4326 ? Math.hypot(a, d) * 111_320.0 : isUtm(epsg) ? Math.hypot(a, d) / middle
                : Math.hypot(a, d);
            double z = Math.log(WORLD_METERS / 256 / Math.max(0.01, meters)) / Math.log(2);
            maxZoom = (int) Math.max(0, Math.min(22, Math.ceil(z)));
        }

        @Override
        public String name() {
            return file.getFileName().toString();
        }

        @Override
        public int minZoom() {
            return Math.max(0, maxZoom - 10);
        }

        @Override
        public int maxZoom() {
            return maxZoom;
        }

        @Override
        public double[] bounds() {
            return bounds.clone();
        }

        @Override
        public BufferedImage tile(int z, int x, int y) throws IOException {
            double north = TileServer.latitude(y, z);
            double south = TileServer.latitude(y + 1.0, z);
            double west = TileServer.longitude(x, z);
            double east = TileServer.longitude(x + 1.0, z);
            if (east < bounds[0] || west > bounds[2] || north < bounds[1] || south > bounds[3]) {
                return null;
            }
            double minCol = Double.MAX_VALUE;
            double minRow = Double.MAX_VALUE;
            double maxCol = -Double.MAX_VALUE;
            double maxRow = -Double.MAX_VALUE;
            for (int i = 0; i <= 8; i++) {
                for (int j = 0; j <= 8; j++) {
                    double[] px = toPixel(TileServer.latitude(y + i / 8.0, z), TileServer.longitude(x + j / 8.0, z));
                    minCol = Math.min(minCol, px[0]);
                    maxCol = Math.max(maxCol, px[0]);
                    minRow = Math.min(minRow, px[1]);
                    maxRow = Math.max(maxRow, px[1]);
                }
            }
            if (Math.min(maxCol, width) <= Math.max(minCol, 0) || Math.min(maxRow, height) <= Math.max(minRow, 0)) {
                return null;
            }
            int[] level = level(Math.max(maxCol - minCol, maxRow - minRow) / 256.0);
            double fx = (double) width / level[1];
            double fy = (double) height / level[2];
            int x0 = (int) Math.max(0, Math.floor(minCol / fx) - 2);
            int y0 = (int) Math.max(0, Math.floor(minRow / fy) - 2);
            int x1 = (int) Math.min(level[1], Math.ceil(maxCol / fx) + 2);
            int y1 = (int) Math.min(level[2], Math.ceil(maxRow / fy) + 2);
            if (x1 <= x0 || y1 <= y0) {
                return null;
            }
            int step = Math.max(1, (int) Math.floor(Math.max(x1 - x0, y1 - y0) / 512.0));
            BufferedImage part;
            synchronized (this) {
                ImageReadParam p = reader.getDefaultReadParam();
                p.setSourceRegion(new Rectangle(x0, y0, x1 - x0, y1 - y0));
                p.setSourceSubsampling(step, step, 0, 0);
                part = reader.read(level[0], p);
            }
            java.awt.image.Raster raster = part.getRaster();
            boolean masked = !Double.isNaN(noData) && !part.getColorModel().hasAlpha();
            double[] sample = new double[raster.getNumBands()];
            BufferedImage out = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
            boolean any = false;
            for (int py = 0; py < 256; py++) {
                double lat = TileServer.latitude(y + (py + 0.5) / 256.0, z);
                for (int qx = 0; qx < 256; qx++) {
                    double[] px = toPixel(lat, TileServer.longitude(x + (qx + 0.5) / 256.0, z));
                    if (px[0] < 0 || px[1] < 0 || px[0] >= width || px[1] >= height) {
                        continue;
                    }
                    int sx = (int) Math.floor((px[0] / fx - x0) / step);
                    int sy = (int) Math.floor((px[1] / fy - y0) / step);
                    if (sx < 0 || sy < 0 || sx >= part.getWidth() || sy >= part.getHeight()
                        || masked && isNoData(raster.getPixel(sx, sy, sample))) {
                        continue;
                    }
                    out.setRGB(qx, py, part.getRGB(sx, sy));
                    any = true;
                }
            }
            return any ? out : null;
        }

        /** The coarsest stored level whose pixels are no larger than a tile pixel needs, as index, width and height. */
        int[] level(double fullPixelsPerTilePixel) {
            int[] best = levels.get(0);
            for (int[] l : levels) {
                if ((double) width / l[1] <= fullPixelsPerTilePixel) {
                    best = l;
                }
            }
            return best;
        }

        private boolean isNoData(double[] sample) {
            for (double v : sample) {
                if (v != noData) {
                    return false;
                }
            }
            return true;
        }

        /** The GDAL NoData value in a classic TIFF's first directory, or NaN, since the JDK reader drops that tag. */
        static double noData(Path file) {
            try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(file)) {
                java.nio.ByteBuffer head = java.nio.ByteBuffer.allocate(8);
                ch.read(head, 0);
                java.nio.ByteOrder order = head.get(0) == 'I' ? java.nio.ByteOrder.LITTLE_ENDIAN
                    : java.nio.ByteOrder.BIG_ENDIAN;
                head.order(order);
                if (head.getShort(2) != 42) {
                    return Double.NaN;
                }
                long ifd = Integer.toUnsignedLong(head.getInt(4));
                java.nio.ByteBuffer count = java.nio.ByteBuffer.allocate(2).order(order);
                ch.read(count, ifd);
                int n = count.getShort(0) & 0xFFFF;
                java.nio.ByteBuffer entries = java.nio.ByteBuffer.allocate(n * 12).order(order);
                ch.read(entries, ifd + 2);
                for (int i = 0; i < n; i++) {
                    if ((entries.getShort(i * 12) & 0xFFFF) != 42113) {
                        continue;
                    }
                    int length = Math.min(entries.getInt(i * 12 + 4), 64);
                    byte[] text = new byte[length];
                    if (length <= 4) {
                        entries.get(i * 12 + 8, text, 0, length);
                    } else {
                        ch.read(java.nio.ByteBuffer.wrap(text), Integer.toUnsignedLong(entries.getInt(i * 12 + 8)));
                    }
                    return Double.parseDouble(new String(text, java.nio.charset.StandardCharsets.US_ASCII)
                        .replace("\0", "").trim());
                }
            } catch (IOException | RuntimeException ex) {
                // Without a readable tag the file has no NoData value.
            }
            return Double.NaN;
        }

        int levelCount() {
            return levels.size();
        }

        /** The picture's corners on the map from the top left going clockwise. */
        List<sa.core.geo.GeoPoint> corners() {
            List<sa.core.geo.GeoPoint> out = new ArrayList<>();
            for (int[] p : new int[][] {{0, 0}, {width, 0}, {width, height}, {0, height}}) {
                double[] ll = toLatLon(a * p[0] + b * p[1] + c, d * p[0] + e * p[1] + f);
                out.add(sa.core.geo.GeoPoint.of(ll[0], ll[1]));
            }
            return out;
        }

        /** The color the file has at a point, or null outside it, for tests. */
        Integer rgbAt(double lat, double lon) throws IOException {
            double[] px = toPixel(lat, lon);
            if (px[0] < 0 || px[1] < 0 || px[0] >= width || px[1] >= height) {
                return null;
            }
            synchronized (this) {
                ImageReadParam p = reader.getDefaultReadParam();
                p.setSourceRegion(new Rectangle((int) px[0], (int) px[1], 1, 1));
                return reader.read(0, p).getRGB(0, 0) & 0xFFFFFF;
            }
        }

        private double[] toPixel(double lat, double lon) {
            double[] m = toMap(lat, lon);
            double det = a * e - b * d;
            double dx = m[0] - c;
            double dy = m[1] - f;
            return new double[] {(e * dx - b * dy) / det, (a * dy - d * dx) / det};
        }

        private double[] toMap(double lat, double lon) {
            if (epsg == 4326) {
                return new double[] {lon, lat};
            }
            if (isUtm(epsg)) {
                int zone = epsg % 100;
                boolean north = epsg / 100 == 326;
                Utm.Coordinate u = Utm.fromGeodetic(lat, lon, zone);
                double northing = u.north() == north ? u.northing() : north ? u.northing() - 10_000_000 : u.northing() + 10_000_000;
                return new double[] {u.easting(), northing};
            }
            return new double[] {Math.toRadians(lon) * MERCATOR_RADIUS, mercatorY(lat)};
        }

        private double[] toLatLon(double x, double y) {
            if (epsg == 4326) {
                return new double[] {y, x};
            }
            if (isUtm(epsg)) {
                boolean north = epsg / 100 == 326;
                var g = Utm.toGeodetic(new Utm.Coordinate(epsg % 100, north, x, y));
                return new double[] {g.latitude(), g.longitude()};
            }
            return new double[] {mercatorLat(y), Math.toDegrees(x / MERCATOR_RADIUS)};
        }

        @Override
        public synchronized void close() {
            reader.dispose();
            try {
                stream.close();
            } catch (IOException ex) {
                // Closing anyway.
            }
        }

        private static boolean isUtm(int code) {
            return code >= 32601 && code <= 32660 || code >= 32701 && code <= 32760;
        }

        private static int[] shorts(TIFFField field) {
            if (field == null) {
                return new int[0];
            }
            int[] out = new int[field.getCount()];
            for (int i = 0; i < out.length; i++) {
                out[i] = field.getAsInt(i);
            }
            return out;
        }

        // A GeoKey's value when it is stored in the directory itself, or -1.
        private static int key(int[] dir, int id) {
            for (int i = 4; i + 3 < dir.length; i += 4) {
                if (dir[i] == id && dir[i + 1] == 0) {
                    return dir[i + 3];
                }
            }
            return -1;
        }

        private static double min(double[] v) {
            return java.util.Arrays.stream(v).min().orElse(0);
        }

        private static double max(double[] v) {
            return java.util.Arrays.stream(v).max().orElse(0);
        }
    }

    /** MBTiles or a Web Mercator GeoPackage, read straight from its SQLite tile table. */
    public static final class SqliteTiles implements Source {
        private final Path file;
        private final Connection db;
        private final boolean geopackage;
        private final String table;
        private final int minZoom;
        private final int maxZoom;
        private final double[] bounds;
        private final String encoding;

        SqliteTiles(Path file, boolean geopackage) throws IOException {
            this.file = file;
            this.geopackage = geopackage;
            try {
                org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
                config.setReadOnly(true);
                db = config.createConnection("jdbc:sqlite:" + file.toAbsolutePath());
                try (Statement s = db.createStatement()) {
                    if (geopackage) {
                        try (ResultSet r = s.executeQuery("SELECT c.table_name, m.srs_id, m.min_x, m.max_x FROM"
                            + " gpkg_contents c JOIN gpkg_tile_matrix_set m ON m.table_name = c.table_name"
                            + " WHERE c.data_type = 'tiles' LIMIT 1")) {
                            if (!r.next()) {
                                throw new IOException("the GeoPackage has no tiles");
                            }
                            table = r.getString(1);
                            if (r.getInt(2) != 3857 || Math.abs(r.getDouble(3) + WORLD_METERS / 2) > 1
                                || Math.abs(r.getDouble(4) - WORLD_METERS / 2) > 1) {
                                throw new IOException("only Web Mercator GeoPackage tiles on the world grid are supported");
                            }
                        }
                        try (ResultSet r = s.executeQuery("SELECT min(zoom_level), max(zoom_level) FROM "
                            + quoted(table))) {
                            r.next();
                            minZoom = r.getInt(1);
                            maxZoom = r.getInt(2);
                        }
                        bounds = extent(s, "SELECT min_x, min_y, max_x, max_y FROM gpkg_contents WHERE table_name = '"
                            + table.replace("'", "''") + "'", true);
                        encoding = "";
                    } else {
                        table = "tiles";
                        Map<String, String> meta = new LinkedHashMap<>();
                        try (ResultSet r = s.executeQuery("SELECT name, value FROM metadata")) {
                            while (r.next()) {
                                meta.put(r.getString(1), r.getString(2));
                            }
                        }
                        try (ResultSet r = s.executeQuery("SELECT min(zoom_level), max(zoom_level) FROM tiles")) {
                            r.next();
                            minZoom = r.getInt(1);
                            maxZoom = r.getInt(2);
                        }
                        encoding = meta.getOrDefault("encoding", "").strip().toLowerCase(Locale.ROOT);
                        String[] b = meta.getOrDefault("bounds", "-180,-85,180,85").split(",");
                        bounds = new double[] {Double.parseDouble(b[0].trim()), Double.parseDouble(b[1].trim()),
                            Double.parseDouble(b[2].trim()), Double.parseDouble(b[3].trim())};
                    }
                }
            } catch (SQLException | RuntimeException ex) {
                throw new IOException(ex.getMessage(), ex);
            }
        }

        // A table name from the file written as an SQL identifier, with any double quotes in it doubled.
        private static String quoted(String name) {
            return "\"" + name.replace("\"", "\"\"") + "\"";
        }

        private static double[] extent(Statement s, String sql, boolean mercator) throws SQLException {
            try (ResultSet r = s.executeQuery(sql)) {
                if (!r.next()) {
                    return new double[] {-180, -85, 180, 85};
                }
                double minX = r.getDouble(1);
                double minY = r.getDouble(2);
                double maxX = r.getDouble(3);
                double maxY = r.getDouble(4);
                return mercator ? new double[] {Math.toDegrees(minX / MERCATOR_RADIUS), mercatorLat(minY),
                    Math.toDegrees(maxX / MERCATOR_RADIUS), mercatorLat(maxY)} : new double[] {minX, minY, maxX, maxY};
            }
        }

        @Override
        public String name() {
            return file.getFileName().toString();
        }

        @Override
        public int minZoom() {
            return minZoom;
        }

        @Override
        public int maxZoom() {
            return maxZoom;
        }

        @Override
        public double[] bounds() {
            return bounds.clone();
        }

        // Missing tiles outside the file's area are clear, so the maps below show instead of this file's coarser tiles.
        @Override
        public BufferedImage tile(int z, int x, int y) throws IOException {
            byte[] b = stored(z, x, y);
            if (b != null) {
                return ImageIO.read(new ByteArrayInputStream(b));
            }
            double north = TileServer.latitude(y, z);
            double south = TileServer.latitude(y + 1.0, z);
            double west = TileServer.longitude(x, z);
            double east = TileServer.longitude(x + 1.0, z);
            boolean inside = west <= bounds[2] && east >= bounds[0] && south <= bounds[3] && north >= bounds[1];
            return inside || z < minZoom || z > maxZoom ? null : TileServer.CLEAR;
        }

        @Override
        public synchronized byte[] stored(int z, int x, int y) throws IOException {
            if (z < minZoom || z > maxZoom) {
                return null;
            }
            int row = geopackage ? y : (1 << z) - 1 - y;
            try (PreparedStatement q = db.prepareStatement("SELECT tile_data FROM " + quoted(table)
                + " WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?")) {
                q.setInt(1, z);
                q.setInt(2, x);
                q.setInt(3, row);
                try (ResultSet r = q.executeQuery()) {
                    return r.next() ? r.getBytes(1) : null;
                }
            } catch (SQLException ex) {
                throw new IOException(ex.getMessage(), ex);
            }
        }

        /** How the tiles encode terrain heights, such as terrarium, or empty for pictures. */
        public String encoding() {
            return encoding;
        }

        @Override
        public synchronized void close() {
            try {
                db.close();
            } catch (SQLException ex) {
                // Closing anyway.
            }
        }
    }
}
