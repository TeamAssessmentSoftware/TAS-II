package sa.app.maps;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.Product;
import sa.core.geo.GeoPoint;

/** Ground heights from the open AWS Terrain Tiles, cached in memory and on disk. */
public final class Elevation {

    private static final Logger LOG = LoggerFactory.getLogger(Elevation.class);
    static final String TILES = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png";
    private static final int SIZE = 256;
    private static final int KEEP = 192;
    // Upper bound on a tile's size.
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final long RETRY_MS = 60_000;

    private final Path cache;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
        .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final Map<String, float[]> tiles = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, float[]> e) {
            return size() > KEEP;
        }
    };
    private final Set<String> loading = ConcurrentHashMap.newKeySet();
    // Tiles being read or downloaded, so callers wanting the same one share a single fetch.
    private final Map<String, CompletableFuture<float[]>> inflight = new ConcurrentHashMap<>();
    private final Map<String, Long> failedAt = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    // The user's loaded elevation files, which win wherever they cover.
    private volatile ElevationFiles local;

    /** Whether the user's loaded elevation files cover a whole latitude and longitude box. */
    public boolean coveredLocally(double west, double south, double east, double north) {
        ElevationFiles f = local;
        return f != null && f.covers(west, south, east, north);
    }

    /** Short hex name for the user's loaded elevation files, which changes whenever they do. */
    public String localVersion() {
        ElevationFiles f = local;
        CRC32 crc = new CRC32();
        if (f != null) {
            for (ElevationFiles.Model m : f.models()) {
                crc.update((m.source() + "|" + modifiedMillis(m.source())).getBytes(StandardCharsets.UTF_8));
            }
        }
        return Long.toHexString(crc.getValue());
    }

    // When a file or folder last changed, or zero when that cannot be read.
    private static long modifiedMillis(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    private double localHeight(double lat, double lon) {
        ElevationFiles f = local;
        return f == null ? Double.NaN : f.height(lat, lon);
    }

    public Elevation(Path cache) {
        this.cache = cache;
    }

    /** Adds a listener called from a background thread when a tile arrives. */
    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** Height lookup result, which can be a height, loading or unavailable. */
    public sealed interface Reading {
        record Meters(double value) implements Reading {
        }

        record Loading() implements Reading {
        }

        record Unavailable() implements Reading {
        }
    }

    /** Picks the tile zoom for an eye height. */
    public static int zoomFor(double eyeHeight) {
        int z = 13 - (int) Math.round(Math.log(Math.max(eyeHeight, 1) / 5_000) / Math.log(2));
        return Math.max(4, Math.min(13, z));
    }

    /** Uses the user's loaded elevation files ahead of the downloaded heights wherever they cover. */
    public void setLocal(ElevationFiles files) {
        local = files;
        // Tiles that failed while offline may now be in a newly loaded height file.
        files.addListener(failedAt::clear);
    }

    /** Returns the height at a point without waiting, fetching the tile if needed. */
    public Reading at(GeoPoint p, int zoom) {
        double own = localHeight(p.latitude(), p.longitude());
        if (!Double.isNaN(own)) {
            return new Reading.Meters(own);
        }
        double lat = Math.max(-85.05, Math.min(85.05, p.latitude()));
        double n = 1 << zoom;
        double fx = (p.longitude() + 180) / 360 * n;
        double r = Math.toRadians(lat);
        double fy = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
        int tx = (int) Math.min(n - 1, Math.max(0, Math.floor(fx)));
        int ty = (int) Math.min(n - 1, Math.max(0, Math.floor(fy)));
        String key = zoom + "/" + tx + "/" + ty;
        float[] t;
        synchronized (tiles) {
            t = tiles.get(key);
        }
        if (t == null) {
            Long failed = failedAt.get(key);
            if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) {
                return new Reading.Unavailable();
            }
            request(zoom, tx, ty, key);
            return new Reading.Loading();
        }
        return new Reading.Meters(sample(t, fx - tx, fy - ty));
    }

    /** Decodes a Terrarium image into heights in meters. */
    static float[] decode(BufferedImage img) {
        int[] rgb = img.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE);
        float[] out = new float[rgb.length];
        for (int i = 0; i < rgb.length; i++) {
            int v = rgb[i];
            out[i] = (float) (((v >> 16) & 0xFF) * 256 + ((v >> 8) & 0xFF) + (v & 0xFF) / 256.0 - 32768);
        }
        return out;
    }

    private void request(int z, int x, int y, String key) {
        if (!loading.add(key)) {
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                tile(z, x, y);
            } finally {
                loading.remove(key);
            }
        });
    }

    /** Returns one tile's heights, waiting for it, or null when it cannot be fetched. */
    public float[] tile(int z, int x, int y) {
        String key = z + "/" + x + "/" + y;
        synchronized (tiles) {
            float[] t = tiles.get(key);
            if (t != null) {
                return t;
            }
        }
        Long failed = failedAt.get(key);
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) {
            return null;
        }
        CompletableFuture<float[]> mine = new CompletableFuture<>();
        CompletableFuture<float[]> other = inflight.putIfAbsent(key, mine);
        if (other != null) {
            return other.join();
        }
        float[] heights = null;
        try {
            heights = load(z, x, y, key);
            return heights;
        } finally {
            inflight.remove(key, mine);
            mine.complete(heights);
        }
    }

    /** Loads the given tiles of one zoom level in parallel and waits for all of them. */
    public void prefetch(int z, List<int[]> xy) throws InterruptedException {
        List<Thread> threads = new ArrayList<>(xy.size());
        for (int[] t : xy) {
            threads.add(Thread.startVirtualThread(() -> tile(z, t[0], t[1])));
        }
        for (Thread t : threads) {
            t.join();
        }
    }

    /** Lists the tiles at a zoom level that cover a latitude and longitude box. */
    static List<int[]> covering(double west, double south, double east, double north, int zoom) {
        int x0 = tileX(west, zoom);
        int x1 = tileX(east, zoom);
        int y0 = tileY(north, zoom);
        int y1 = tileY(south, zoom);
        List<int[]> out = new ArrayList<>();
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                out.add(new int[] {x, y});
            }
        }
        return out;
    }

    private static int tileX(double lon, int zoom) {
        double n = 1 << zoom;
        return (int) Math.min(n - 1, Math.max(0, Math.floor((lon + 180) / 360 * n)));
    }

    private static int tileY(double lat, int zoom) {
        double n = 1 << zoom;
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        return (int) Math.min(n - 1, Math.max(0, Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n)));
    }

    // Reads a tile from disk or the network and keeps it in memory.
    private float[] load(int z, int x, int y, String key) {
        try {
            Path file = cache.resolve(z + "").resolve(x + "").resolve(y + ".png");
            ElevationFiles own = local;
            byte[] png = own == null ? null : own.heightTile(z, x, y);
            if (png == null) {
                png = Files.isRegularFile(file) ? Files.readAllBytes(file) : download(z, x, y, file);
            }
            BufferedImage img = png.length > MAX_BYTES ? null : ImageIO.read(new ByteArrayInputStream(png));
            if (img == null || img.getWidth() != SIZE || img.getHeight() != SIZE) {
                throw new IOException("not a terrain tile");
            }
            float[] heights = decode(img);
            synchronized (tiles) {
                tiles.put(key, heights);
            }
            failedAt.remove(key);
            listeners.forEach(Runnable::run);
            return heights;
        } catch (IOException | RuntimeException e) {
            LOG.debug("no elevation tile {}: {}", key, e.getMessage());
            failedAt.put(key, System.currentTimeMillis());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Most detailed loaded height at a point, at least sea level, else a coarse tile's when fetch allows, else NaN. */
    public double ground(double lat, double lon, boolean fetch) {
        double own = localHeight(lat, lon);
        if (!Double.isNaN(own)) {
            return Math.max(0, own);
        }
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        double mx = (lon + 180) / 360;
        double my = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
        synchronized (tiles) {
            for (int z = 15; z >= 8; z--) {
                int n = 1 << z;
                int tx = (int) Math.min(n - 1, Math.max(0, Math.floor(mx * n)));
                int ty = (int) Math.min(n - 1, Math.max(0, Math.floor(my * n)));
                float[] t = tiles.get(z + "/" + tx + "/" + ty);
                if (t != null) {
                    return Math.max(0, sample(t, mx * n - tx, my * n - ty));
                }
            }
        }
        if (fetch && at(GeoPoint.of(lat, lon), 12) instanceof Reading.Meters m) {
            return Math.max(0, m.value());
        }
        return Double.NaN;
    }

    /** Returns the height at a point, waiting for tiles, or NaN. */
    public double heightAt(double lat, double lon, int zoom) {
        double own = localHeight(lat, lon);
        if (!Double.isNaN(own)) {
            return own;
        }
        double clamped = Math.max(-85.05, Math.min(85.05, lat));
        double n = 1 << zoom;
        double fx = (lon + 180) / 360 * n;
        double r = Math.toRadians(clamped);
        double fy = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
        int tx = (int) Math.min(n - 1, Math.max(0, Math.floor(fx)));
        int ty = (int) Math.min(n - 1, Math.max(0, Math.floor(fy)));
        float[] t = tile(zoom, tx, ty);
        return t == null ? Double.NaN : sample(t, fx - tx, fy - ty);
    }

    // Bilinear sample clamped to the tile.
    private static double sample(float[] t, double u, double v) {
        double px = Math.max(0, Math.min(SIZE - 1.001, u * SIZE - 0.5));
        double py = Math.max(0, Math.min(SIZE - 1.001, v * SIZE - 0.5));
        int x0 = (int) px;
        int y0 = (int) py;
        double ax = px - x0;
        double ay = py - y0;
        double top = t[y0 * SIZE + x0] * (1 - ax) + t[y0 * SIZE + x0 + 1] * ax;
        double bottom = t[(y0 + 1) * SIZE + x0] * (1 - ax) + t[(y0 + 1) * SIZE + x0 + 1] * ax;
        return top * (1 - ay) + bottom * ay;
    }

    private byte[] download(int z, int x, int y, Path file) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(String.format(TILES, z, x, y)))
            .timeout(Duration.ofSeconds(15)).header("User-Agent", Product.userAgent()).GET().build();
        HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (res.statusCode() != 200 || res.body().length > MAX_BYTES) {
            throw new IOException("HTTP " + res.statusCode());
        }
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".part");
        Files.write(tmp, res.body());
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        return res.body();
    }
}
