package sa.app.maps;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import sa.app.Product;
import sa.core.geo.TileCover;
import sa.engine.ImagerySource;
import sa.engine.TimeTokens;

/** Saves the tiles of chosen map layers over an area into MBTiles files that work without a network. */
public final class MapSets {

    /** Makes the address of one Web Mercator tile, with rows counted from the north. */
    public interface Tiles {
        String url(int z, int x, int y) throws IOException;
    }

    /** A layer the builder can save, with its zooms, or the reason it cannot. */
    public record Choice(String name, Tiles tiles, Map<String, String> headers, int minZoom, int maxZoom, String credit,
                         boolean heights, String refusal) {
        public boolean allowed() {
            return refusal == null;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** What to build: the area, the layers, the zooms wanted, and the folder the files go in. */
    public record Plan(TileCover area, List<Choice> layers, int fromZoom, int toZoom, Path folder) {
    }

    /** How far a build has got. */
    public record Progress(String layer, long done, long total, long saved, long bytes, long missing, long failed) {
    }

    /** What a build left behind, finished or stopped. */
    public record Result(List<Path> imagery, List<Path> heights, long saved, long had, long missing, long failed,
                         long bytes, boolean stopped) {
    }

    /** The most tiles one build may fetch. */
    public static final long MAX_TILES = 250_000;
    static final String HEIGHTS = "Terrain heights";
    private static final String HEIGHTS_CREDIT = "Terrain Tiles on AWS: ArcticDEM, Geoscience Australia, DGM Austria,"
        + " Government of Canada open data, Copernicus EU-DEM, NOAA ETOPO1, INEGI, LINZ, Kartverket, Environment Agency,"
        + " USGS 3DEP, GMTED2010 and SRTM";
    private static final String TERMS = "its provider's terms do not allow saving its tiles for use offline";
    // Tile servers whose own terms forbid bulk or offline downloads.
    private static final Pattern NO_OFFLINE = Pattern.compile("(^|\\.)(tile\\.openstreetmap\\.org|openstreetmap\\.fr"
        + "|arcgisonline\\.com|maptiles\\.arcgis\\.com|opentopomap\\.org|versatiles\\.org|maps\\.eox\\.at"
        + "|virtualearth\\.net|googleapis\\.com|google\\.com)$");
    private static final int PARALLEL = 4;
    private static final int ATTEMPTS = 4;
    private static final long REPORT_MS = 250;
    private static final double HALF = Math.PI * 6378137.0;

    private MapSets() {
    }

    /** What each imagery layer in the stack can save, or why not, then the terrain heights. */
    public static List<Choice> choices(MapLayers layers) {
        List<Choice> out = new ArrayList<>();
        for (MapLayers.Layer l : layers.layers()) {
            l.source().map(src -> choice(l.key(), l.name(), src)).ifPresent(out::add);
        }
        out.add(heights());
        return out;
    }

    /** The terrain heights TAS II's 3D terrain and height readouts use, from the open AWS Terrain Tiles. */
    static Choice heights() {
        return new Choice(HEIGHTS, (z, x, y) -> String.format(Locale.ROOT, Elevation.TILES, z, x, y), Map.of(), 0, 15,
            HEIGHTS_CREDIT, true, null);
    }

    /** What a layer can save, or null for a layer TAS II draws from local files. */
    static Choice choice(String key, String name, ImagerySource src) {
        ImagerySource live = TimeTokens.resolve(src, Instant.now());
        boolean denied = !key.startsWith("custom:") && !catalogAllows(key);
        return switch (live) {
            case ImagerySource.UrlTemplate u -> isLocal(u.url()) ? null
                : make(name, u.url(), (z, x, y) -> xyz(u.url(), z, x, y), u.headers(), u.minLevel(), u.maxLevel(),
                    u.credit(), denied, u.geographic() ? "it uses geographic tiles, which map sets do not hold" : null);
            case ImagerySource.Wms w -> make(name, w.url(), (z, x, y) -> wms(w, z, x, y), w.headers(), 0, w.maxLevel(),
                w.credit(), denied, null);
            case ImagerySource.Wmts w -> make(name, w.url(), (z, x, y) -> wmts(w, z, x, y), w.headers(), 0,
                w.maxLevel(), w.credit(), denied, w.geographic() ? "it uses geographic tiles, which map sets do not hold"
                    : null);
            case ImagerySource.Tms t -> make(name, t.url(), new TmsTiles(t), t.headers(), 0, t.maxLevel(), t.credit(),
                denied, null);
            case ImagerySource.Bing b -> refused(name, TERMS);
            case ImagerySource.Google2D g -> refused(name, TERMS);
            case ImagerySource.Azure a -> refused(name, TERMS);
            case ImagerySource.Ion i -> refused(name, TERMS);
        };
    }

    private static Choice make(String name, String url, Tiles tiles, Map<String, String> headers, int min, int max,
                               String credit, boolean denied, String unsupported) {
        String refusal = unsupported != null ? unsupported : denied || forbids(url) ? TERMS : null;
        return new Choice(name, tiles, headers == null ? Map.of() : headers, Math.max(0, min),
            max > 0 ? Math.min(max, 22) : 19, credit == null ? "" : credit, false, refusal);
    }

    private static Choice refused(String name, String why) {
        return new Choice(name, null, Map.of(), 0, 0, "", false, why);
    }

    private static boolean catalogAllows(String id) {
        try {
            var spec = MapCatalog.entry(id).spec();
            return spec.has("download") && spec.get("download").getAsBoolean();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Whether a tile server's own terms forbid bulk or offline downloads. */
    static boolean forbids(String url) {
        String host = host(url);
        return host != null && NO_OFFLINE.matcher(host).find();
    }

    private static boolean isLocal(String url) {
        String host = host(url);
        return "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host) || "[::1]".equals(host);
    }

    private static String host(String url) {
        try {
            String h = URI.create(url.replaceAll("\\{[^}]*}", "0")).getHost();
            return h == null ? null : h.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Fills an XYZ template, with {y} counted from the north, {-y} from the south, and a Web Mercator box. */
    static String xyz(String template, int z, int x, int y) {
        double size = 2 * HALF / (1L << z);
        double west = -HALF + x * size;
        double north = HALF - y * size;
        String box = num(west) + "," + num(north - size) + "," + num(west + size) + "," + num(north);
        return template.replace("{bbox-epsg-3857}", box)
            .replace("{minimumX}", num(west)).replace("{minimumY}", num(north - size))
            .replace("{maximumX}", num(west + size)).replace("{maximumY}", num(north))
            .replace("{z}", Integer.toString(z)).replace("{x}", Integer.toString(x))
            .replace("{-y}", Integer.toString((1 << z) - 1 - y)).replace("{reverseY}", Integer.toString((1 << z) - 1 - y))
            .replace("{y}", Integer.toString(y));
    }

    /** A WMS GetMap request for one tile in Web Mercator. */
    static String wms(ImagerySource.Wms w, int z, int x, int y) {
        double size = 2 * HALF / (1L << z);
        double west = -HALF + x * size;
        double north = HALF - y * size;
        String format = w.format() == null || w.format().isBlank() ? "image/png" : w.format();
        return join(w.url(), "SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=" + enc(w.layers()) + "&STYLES=&CRS=EPSG:3857"
            + "&BBOX=" + num(west) + "," + num(north - size) + "," + num(west + size) + "," + num(north)
            + "&WIDTH=256&HEIGHT=256&FORMAT=" + enc(format) + "&TRANSPARENT=TRUE");
    }

    /** A WMTS GetTile request, or a filled RESTful template, with the zoom level as the tile matrix. */
    static String wmts(ImagerySource.Wmts w, int z, int x, int y) {
        String style = w.style() == null || w.style().isBlank() ? "default" : w.style();
        if (w.url().toLowerCase(Locale.ROOT).contains("{tilematrix}")) {
            Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            values.put("TileMatrixSet", w.tileMatrixSet());
            values.put("TileMatrix", Integer.toString(z));
            values.put("TileRow", Integer.toString(y));
            values.put("TileCol", Integer.toString(x));
            values.put("Style", style);
            values.put("Layer", w.layer());
            Matcher m = Pattern.compile("\\{([A-Za-z]+)}").matcher(w.url());
            StringBuilder out = new StringBuilder();
            while (m.find()) {
                String v = values.get(m.group(1));
                m.appendReplacement(out, Matcher.quoteReplacement(v != null ? v : m.group()));
            }
            m.appendTail(out);
            return out.toString();
        }
        String format = w.format() == null || w.format().isBlank() ? "image/png" : w.format();
        return join(w.url(), "SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=" + enc(w.layer()) + "&STYLE=" + enc(style)
            + "&TILEMATRIXSET=" + enc(w.tileMatrixSet()) + "&TILEMATRIX=" + z + "&TILEROW=" + y + "&TILECOL=" + x
            + "&FORMAT=" + enc(format));
    }

    // Tile addresses for a TMS server, read from its tile map resource the first time one is needed.
    private static final class TmsTiles implements Tiles {
        private final ImagerySource.Tms source;
        private Map<Integer, String> sets;
        private String extension;

        TmsTiles(ImagerySource.Tms source) {
            this.source = source;
        }

        @Override
        public synchronized String url(int z, int x, int y) throws IOException {
            if (sets == null) {
                read();
            }
            String base = sets.getOrDefault(z, trim(source.url()) + "/" + z);
            return base + "/" + x + "/" + ((1 << z) - 1 - y) + "." + extension;
        }

        private void read() throws IOException {
            sets = new TreeMap<>();
            extension = source.fileExtension() == null || source.fileExtension().isBlank() ? "png"
                : source.fileExtension();
            String url = source.url().endsWith(".xml") ? source.url() : trim(source.url()) + "/tilemapresource.xml";
            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", Product.userAgent());
            source.headers().forEach(rb::header);
            try {
                HttpResponse<InputStream> r = HttpClient.newHttpClient().send(rb.build(),
                    HttpResponse.BodyHandlers.ofInputStream());
                if (r.statusCode() != 200) {
                    r.body().close();
                    return;
                }
                DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                f.setExpandEntityReferences(false);
                Document doc;
                try (InputStream in = r.body()) {
                    doc = f.newDocumentBuilder().parse(in);
                }
                NodeList srs = doc.getElementsByTagName("SRS");
                String code = srs.getLength() > 0 ? srs.item(0).getTextContent().trim().toUpperCase(Locale.ROOT) : "";
                if (code.contains("4326")) {
                    throw new IOException("the TMS server uses geographic tiles, which map sets do not hold");
                }
                NodeList format = doc.getElementsByTagName("TileFormat");
                if (format.getLength() > 0 && !((Element) format.item(0)).getAttribute("extension").isBlank()
                    && (source.fileExtension() == null || source.fileExtension().isBlank())) {
                    extension = ((Element) format.item(0)).getAttribute("extension");
                }
                NodeList tileSets = doc.getElementsByTagName("TileSet");
                for (int i = 0; i < tileSets.getLength(); i++) {
                    Element t = (Element) tileSets.item(i);
                    String order = t.getAttribute("order");
                    String href = t.getAttribute("href");
                    if (!order.isBlank() && !href.isBlank()) {
                        sets.put(Integer.parseInt(order.trim()), URI.create(url).resolve(href).toString());
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("stopped", e);
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("could not read the TMS tile map: " + e.getMessage(), e);
            }
        }

        private static String trim(String url) {
            return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        }
    }

    /** How many tiles one layer of a plan covers, clamped to the zooms the layer serves. */
    public static long tiles(TileCover area, Choice c, int from, int to) {
        long n = 0;
        for (int z = Math.max(from, c.minZoom()); z <= Math.min(to, c.maxZoom()); z++) {
            n += area.count(z);
            if (n > MAX_TILES * 4) {
                break;
            }
        }
        return n;
    }

    /** The file a layer is saved to in a map set's folder. */
    public static Path file(Path folder, Choice c) {
        String safe = c.name().replaceAll("[^A-Za-z0-9 ._()-]", "_").strip();
        if (safe.isEmpty() || safe.chars().allMatch(ch -> ch == '.')) {
            safe = "Layer";
        }
        return folder.resolve((safe.length() > 80 ? safe.substring(0, 80) : safe) + ".mbtiles");
    }

    /** Fetches one tile as a sample of the layer's tile size, or returns null when it cannot. */
    public static byte[] sample(Choice c, int z, int x, int y) throws InterruptedException {
        Fetched f = fetch(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build(), c, z, x, y, 2, () -> false);
        return f.image();
    }

    /** Downloads every tile of a plan that the files do not have yet, reporting as it goes, until done or stopped. */
    public static Result build(Plan plan, Consumer<Progress> progress, BooleanSupplier stop) throws IOException {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
        long total = 0;
        for (Choice c : plan.layers()) {
            total += tiles(plan.area(), c, plan.fromZoom(), plan.toZoom());
        }
        AtomicLong done = new AtomicLong();
        AtomicLong saved = new AtomicLong();
        AtomicLong had = new AtomicLong();
        AtomicLong missing = new AtomicLong();
        AtomicLong failed = new AtomicLong();
        AtomicLong bytes = new AtomicLong();
        AtomicLong reported = new AtomicLong();
        List<Path> imagery = new ArrayList<>();
        List<Path> heights = new ArrayList<>();
        boolean stopped = false;
        for (Choice c : plan.layers()) {
            Path file = file(plan.folder(), c);
            long all = total;
            Runnable report = () -> {
                long now = System.currentTimeMillis();
                long last = reported.get();
                if (now - last >= REPORT_MS && reported.compareAndSet(last, now)) {
                    progress.accept(new Progress(c.name(), done.get(), all, saved.get(), bytes.get(), missing.get(),
                        failed.get()));
                }
            };
            AtomicReference<IOException> broken = new AtomicReference<>();
            try (MbTilesWriter out = new MbTilesWriter(file, c.name(), c.credit(), c.heights())) {
                Semaphore slots = new Semaphore(PARALLEL);
                for (int z = Math.max(plan.fromZoom(), c.minZoom()); z <= Math.min(plan.toZoom(), c.maxZoom()); z++) {
                    int zoom = z;
                    boolean finished = plan.area().forEach(z, (x, y) -> {
                        if (stop.getAsBoolean() || broken.get() != null) {
                            return false;
                        }
                        try {
                            if (out.has(zoom, x, y)) {
                                had.incrementAndGet();
                                done.incrementAndGet();
                                report.run();
                                return true;
                            }
                        } catch (IOException e) {
                            broken.compareAndSet(null, e);
                            return false;
                        }
                        slots.acquireUninterruptibly();
                        Thread.ofVirtual().name("mapset-tile").start(() -> {
                            try {
                                Fetched f = fetch(http, c, zoom, x, y, ATTEMPTS, stop);
                                if (f.image() != null) {
                                    out.put(zoom, x, y, f.image());
                                    saved.incrementAndGet();
                                    bytes.addAndGet(f.image().length);
                                } else if (f.missing()) {
                                    missing.incrementAndGet();
                                } else {
                                    failed.incrementAndGet();
                                }
                            } catch (IOException e) {
                                broken.compareAndSet(null, e);
                            } catch (InterruptedException e) {
                                failed.incrementAndGet();
                            } finally {
                                done.incrementAndGet();
                                slots.release();
                                report.run();
                            }
                        });
                        return true;
                    });
                    if (!finished) {
                        break;
                    }
                }
                slots.acquireUninterruptibly(PARALLEL);
                out.finish(plan.area().bounds());
            }
            if (broken.get() != null) {
                throw broken.get();
            }
            (c.heights() ? heights : imagery).add(file);
            if (stop.getAsBoolean()) {
                stopped = true;
                break;
            }
        }
        progress.accept(new Progress("", done.get(), total, saved.get(), bytes.get(), missing.get(), failed.get()));
        return new Result(imagery, heights, saved.get(), had.get(), missing.get(), failed.get(), bytes.get(), stopped);
    }

    // One tile's bytes, or none because the server has no tile there, or none because every try failed.
    private record Fetched(byte[] image, boolean missing) {
    }

    // Downloads one tile, trying again after network errors and busy replies, and waiting as long as the server asks.
    private static Fetched fetch(HttpClient http, Choice c, int z, int x, int y, int attempts, BooleanSupplier stop)
        throws InterruptedException {
        String url;
        try {
            url = c.tiles().url(z, x, y);
        } catch (IOException | RuntimeException e) {
            return new Fetched(null, false);
        }
        long wait = 1000;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", Product.userAgent()).header("Accept", "image/png,image/jpeg,image/*;q=0.8");
                c.headers().forEach((name, value) -> {
                    try {
                        rb.header(name, value);
                    } catch (IllegalArgumentException e) {
                        // Headers the HTTP client sets itself, such as Host, are left to it.
                    }
                });
                HttpResponse<byte[]> r = http.send(rb.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                int code = r.statusCode();
                if (code == 200 && TileServer.imageType(r.body()) != null) {
                    return new Fetched(r.body(), false);
                }
                if (code == 204 || code == 404) {
                    return new Fetched(null, true);
                }
                if (code == 429 || code == 503) {
                    wait = r.headers().firstValue("Retry-After").map(MapSets::seconds).map(s -> s * 1000).orElse(wait);
                } else if (code < 500) {
                    return new Fetched(null, false);
                }
            } catch (IOException e) {
                // Network errors are tried again after a pause.
            } catch (IllegalArgumentException e) {
                return new Fetched(null, false);
            }
            if (attempt == attempts || stop.getAsBoolean()) {
                break;
            }
            Thread.sleep(Math.min(wait, 120_000));
            wait *= 2;
        }
        return new Fetched(null, false);
    }

    private static long seconds(String retryAfter) {
        try {
            return Math.max(1, Long.parseLong(retryAfter.trim()));
        } catch (NumberFormatException e) {
            return 30;
        }
    }

    private static String join(String url, String query) {
        if (url.endsWith("?") || url.endsWith("&")) {
            return url + query;
        }
        return url + (url.contains("?") ? "&" : "?") + query;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.6f", v);
    }
}
