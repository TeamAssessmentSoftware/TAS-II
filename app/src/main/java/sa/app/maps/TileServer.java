package sa.app.maps;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Serves map tiles TAS II makes itself, such as imagery files and Terrain Discovery, to the globes on loopback. */
public final class TileServer implements AutoCloseable {

    /** Makes one 256 pixel Web Mercator tile, or returns null where it has nothing to show. */
    public interface Source {
        BufferedImage tile(int z, int x, int y) throws IOException;
    }

    private static final Logger LOG = LoggerFactory.getLogger(TileServer.class);
    private static final Pattern TILE = Pattern.compile("^/tiles/([A-Za-z0-9_-]{1,64})/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png$");

    private final HttpServer http;
    private final Map<String, Source> sources = new ConcurrentHashMap<>();

    public TileServer() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 32);
        http.createContext("/tiles/", this::handle);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.start();
    }

    /** Serves a source under an id and returns the URL template a map layer reads it from. */
    public String register(String id, Source source) {
        sources.put(id, source);
        return "http://127.0.0.1:" + http.getAddress().getPort() + "/tiles/" + id + "/{z}/{x}/{y}.png";
    }

    public void unregister(String id) {
        sources.remove(id);
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            Matcher m = TILE.matcher(x.getRequestURI().getPath());
            Source s = m.matches() ? sources.get(m.group(1)) : null;
            BufferedImage img = null;
            if (s != null) {
                int z = Integer.parseInt(m.group(2));
                int tx = Integer.parseInt(m.group(3));
                int ty = Integer.parseInt(m.group(4));
                if (z <= 24 && tx < (1L << z) && ty < (1L << z)) {
                    img = s.tile(z, tx, ty);
                }
            }
            if (img == null) {
                x.sendResponseHeaders(404, -1);
                return;
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(img, "png", png);
            x.getResponseHeaders().set("Content-Type", "image/png");
            x.getResponseHeaders().set("Cache-Control", "no-store");
            x.sendResponseHeaders(200, png.size());
            try (OutputStream o = x.getResponseBody()) {
                png.writeTo(o);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("tile {} failed: {}", x.getRequestURI(), e.toString());
        }
    }

    /** The latitude of a Web Mercator tile row edge in degrees. */
    public static double latitude(double row, int z) {
        double n = Math.PI - 2 * Math.PI * row / (1L << z);
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }

    /** The longitude of a Web Mercator tile column edge in degrees. */
    public static double longitude(double column, int z) {
        return column / (1L << z) * 360.0 - 180.0;
    }

    @Override
    public void close() {
        http.stop(0);
    }
}
