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

/** Serves map tiles TAS II makes itself, and the files of loaded 3D models, to the globes on loopback. */
public final class TileServer implements AutoCloseable {

    /** Makes one 256 pixel Web Mercator tile, or returns null where it has nothing to show. */
    public interface Source {
        BufferedImage tile(int z, int x, int y) throws IOException;

        /** The tile's stored PNG, JPEG, GIF or WebP bytes when the source keeps them, or null to draw it instead. */
        default byte[] stored(int z, int x, int y) throws IOException {
            return null;
        }
    }

    /** A clear tile, for places a source knows it has nothing to draw, so the maps below show through. */
    public static final BufferedImage CLEAR = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);

    private static final Logger LOG = LoggerFactory.getLogger(TileServer.class);
    private static final byte[] CLEAR_PNG = png(CLEAR);
    private static final Pattern TILE = Pattern.compile("^/tiles/([A-Za-z0-9_-]{1,64})/(\\d{1,2})/(\\d{1,7})/(\\d{1,7})\\.png$");

    /** Gives a file's bytes by its path inside a served folder or archive, or null when there is none. */
    public interface Files {
        byte[] read(String path) throws IOException;
    }

    private static final Pattern FILE = Pattern.compile("^/files/([A-Za-z0-9_-]{1,64})/(.+)$");

    private final HttpServer http;
    private final Map<String, Source> sources = new ConcurrentHashMap<>();
    private final Map<String, Files> folders = new ConcurrentHashMap<>();

    public TileServer() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 32);
        http.createContext("/tiles/", this::handle);
        http.createContext("/files/", this::handleFile);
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

    /** Serves files, such as a 3D model's tileset, under an id and returns the address of the folder they are in. */
    public String registerFiles(String id, Files files) {
        folders.put(id, files);
        return "http://127.0.0.1:" + http.getAddress().getPort() + "/files/" + id + "/";
    }

    public void unregisterFiles(String id) {
        folders.remove(id);
    }

    private void handleFile(HttpExchange x) throws IOException {
        try (x) {
            Matcher m = FILE.matcher(x.getRequestURI().getPath());
            Files f = m.matches() ? folders.get(m.group(1)) : null;
            String path = m.matches() ? m.group(2) : "";
            byte[] body = f == null || path.contains("..") || path.startsWith("/") ? null : f.read(path);
            if (body == null) {
                x.sendResponseHeaders(404, -1);
                return;
            }
            String lower = path.toLowerCase(java.util.Locale.ROOT);
            String type = lower.endsWith(".json") ? "application/json" : lower.endsWith(".glb") ? "model/gltf-binary"
                : lower.endsWith(".gltf") ? "model/gltf+json" : imageType(body) != null ? imageType(body)
                : "application/octet-stream";
            x.getResponseHeaders().set("Content-Type", type);
            x.getResponseHeaders().set("Cache-Control", "no-store");
            x.sendResponseHeaders(200, body.length);
            try (OutputStream o = x.getResponseBody()) {
                o.write(body);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("file {} failed: {}", x.getRequestURI(), e.toString());
        }
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            Matcher m = TILE.matcher(x.getRequestURI().getPath());
            Source s = m.matches() ? sources.get(m.group(1)) : null;
            byte[] body = null;
            String type = null;
            if (s != null) {
                int z = Integer.parseInt(m.group(2));
                int tx = Integer.parseInt(m.group(3));
                int ty = Integer.parseInt(m.group(4));
                if (z <= 24 && tx < (1L << z) && ty < (1L << z)) {
                    body = s.stored(z, tx, ty);
                    type = body == null ? null : imageType(body);
                    if (type == null) {
                        BufferedImage img = s.tile(z, tx, ty);
                        if (img != null) {
                            body = img == CLEAR ? CLEAR_PNG : png(img);
                            type = "image/png";
                        }
                    }
                }
            }
            if (type == null) {
                x.sendResponseHeaders(404, -1);
                return;
            }
            x.getResponseHeaders().set("Content-Type", type);
            x.getResponseHeaders().set("Cache-Control", "no-store");
            x.sendResponseHeaders(200, body.length);
            try (OutputStream o = x.getResponseBody()) {
                o.write(body);
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("tile {} failed: {}", x.getRequestURI(), e.toString());
        }
    }

    private static byte[] png(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The media type of PNG, JPEG, GIF or WebP bytes, or null for anything else. */
    public static String imageType(byte[] b) {
        if (b.length > 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length > 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length > 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') {
            return "image/gif";
        }
        if (b.length > 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E'
            && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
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
