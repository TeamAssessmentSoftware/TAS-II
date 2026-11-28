package sa.app.maps;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.Product;
import sa.core.geo.GeoPoint;

/**
 * Ground height above mean sea level for the status line's Elev, from the open AWS Terrain Tiles (Terrarium
 * PNGs, no key), the source TAS used. Tiles are kept in memory and in the cache folder, so places already seen
 * still answer offline. Lookups never wait: a missing tile is fetched in the background and listeners are told.
 */
public final class Elevation {

    private static final Logger LOG = LoggerFactory.getLogger(Elevation.class);
    private static final String TILES = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png";
    private static final int SIZE = 256;
    private static final int KEEP = 48;
    // a Terrarium tile is well under this; anything larger is not one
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
    private final Map<String, Long> failedAt = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public Elevation(Path cache) {
        this.cache = cache;
    }

    /** Runs on a background thread when a tile arrives, so a readout waiting for it can redraw. */
    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** What the readout shows for a point: a height, still loading, or not available. */
    public sealed interface Reading {
        record Metres(double value) implements Reading {
        }

        record Loading() implements Reading {
        }

        record Unavailable() implements Reading {
        }
    }

    /** The detail to ask for at an eye height: finer close in, coarser from space where the pointer moves far. */
    public static int zoomFor(double eyeHeight) {
        int z = 13 - (int) Math.round(Math.log(Math.max(eyeHeight, 1) / 5_000) / Math.log(2));
        return Math.max(4, Math.min(13, z));
    }

    /** The height at {@code p} from tiles at {@code zoom}, without waiting; asks for the tile when it is missing. */
    public Reading at(GeoPoint p, int zoom) {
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
        return new Reading.Metres(sample(t, fx - tx, fy - ty));
    }

    /** Heights in metres from a Terrarium image: red × 256 + green + blue / 256 − 32768. */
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
                listeners.forEach(Runnable::run);
            }
        });
    }

    /**
     * The heights of one Terrarium tile, from memory, the cache folder or the network, waiting for it; null when
     * it cannot be had. TerrainServer builds the globe's 3D terrain from these.
     */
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
        try {
            Path file = cache.resolve(z + "").resolve(x + "").resolve(y + ".png");
            byte[] png = Files.isRegularFile(file) ? Files.readAllBytes(file) : download(z, x, y, file);
            BufferedImage img = png.length > MAX_BYTES ? null : ImageIO.read(new ByteArrayInputStream(png));
            if (img == null || img.getWidth() != SIZE || img.getHeight() != SIZE) {
                throw new IOException("not a terrain tile");
            }
            float[] heights = decode(img);
            synchronized (tiles) {
                tiles.put(key, heights);
            }
            failedAt.remove(key);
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

    /** The height at a point from tiles at {@code zoom}, waiting for them; NaN when they cannot be had. */
    public double heightAt(double lat, double lon, int zoom) {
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

    // bilinear between the four nearest pixel centres of a tile, kept inside it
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
