package sa.app.maps;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Local server for quantized-mesh terrain built from open height tiles. */
public final class TerrainServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TerrainServer.class);
    // One level below the height tiles' zoom 15.
    private static final int MAX_LEVEL = 14;
    private static final int GRID = 65;
    // Changes whenever meshes are built differently, so tiles cached from older builds are not reused.
    private static final int MESH_VERSION = 2;
    private static final Pattern LAYER = Pattern.compile("^/terrain/v[0-9a-f-]{1,40}/layer\\.json$");
    private static final Pattern TILE =
        Pattern.compile("^/terrain/v[0-9a-f-]{1,40}/(\\d{1,2})/(\\d{1,6})/(\\d{1,6})\\.terrain$");

    private final HttpServer http;
    private final Elevation elevation;

    public TerrainServer(Elevation elevation) throws IOException {
        this.elevation = elevation;
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 32);
        http.createContext("/terrain/", this::handle);
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.start();
        LOG.info("terrain on {}", layerUrl());
    }

    /** Address of the terrain's layer.json, which names the mesh version and the user's loaded elevation files. */
    public String layerUrl() {
        return "http://127.0.0.1:" + http.getAddress().getPort() + "/terrain/v" + MESH_VERSION + "-"
            + elevation.localVersion() + "/layer.json";
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            String path = x.getRequestURI().getPath();
            if (!"GET".equals(x.getRequestMethod())) {
                send(x, 405, "text/plain", new byte[0], null);
            } else if (LAYER.matcher(path).matches()) {
                send(x, 200, "application/json", layer().getBytes(StandardCharsets.UTF_8), "max-age=86400");
            } else {
                Matcher m = TILE.matcher(path);
                if (!m.matches()) {
                    send(x, 404, "text/plain", new byte[0], null);
                    return;
                }
                tile(x, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            }
        } catch (RuntimeException e) {
            LOG.warn("terrain request {} failed", x.getRequestURI(), e);
        }
    }

    // Geographic tiling with two tiles at level 0 and rows from the south.
    private void tile(HttpExchange x, int z, int col, int row) throws IOException {
        if (z > MAX_LEVEL || col >= 2L << z || row >= 1L << z) {
            send(x, 404, "text/plain", new byte[0], null);
            return;
        }
        double size = 180.0 / (1 << z);
        double west = -180 + col * size;
        double south = -90 + row * size;
        // One zoom below the tile's own gives one height pixel per mesh sample, all the detail 65 samples can show.
        int heightZoom = Math.max(0, z - 1);
        try {
            // Tiles the user's elevation files cover need nothing from the network.
            if (!elevation.coveredLocally(west, south, west + size, south + size)) {
                elevation.prefetch(heightZoom, Elevation.covering(west, south, west + size, south + size, heightZoom));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        boolean[] missing = {false};
        byte[] mesh = QuantizedMesh.encode(west, south, west + size, south + size, GRID, (lat, lon) -> {
            double h = elevation.heightAt(lat, lon, heightZoom);
            if (Double.isNaN(h)) {
                missing[0] = true;
            }
            // The data includes the sea floor, so water is held at sea level.
            return Math.max(0, h);
        });
        send(x, 200, "application/vnd.quantized-mesh", mesh, missing[0] ? "no-store" : "max-age=2592000");
    }

    private static String layer() {
        StringBuilder available = new StringBuilder();
        for (int z = 0; z <= MAX_LEVEL; z++) {
            available.append(z == 0 ? "" : ",").append("[{\"startX\":0,\"startY\":0,\"endX\":")
                .append((2L << z) - 1).append(",\"endY\":").append((1L << z) - 1).append("}]");
        }
        return "{\"tilejson\":\"2.1.0\",\"name\":\"Terrain\",\"version\":\"1.0.0\",\"format\":\"quantized-mesh-1.0\","
            + "\"scheme\":\"tms\",\"tiles\":[\"{z}/{x}/{y}.terrain\"],\"minzoom\":0,\"maxzoom\":" + MAX_LEVEL + ","
            + "\"projection\":\"EPSG:4326\",\"bounds\":[-180,-90,180,90],\"extensions\":[],"
            + "\"available\":[" + available + "]}";
    }

    private static void send(HttpExchange x, int status, String type, byte[] body, String cache) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        if (cache != null) {
            x.getResponseHeaders().set("Cache-Control", cache);
        }
        x.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream o = x.getResponseBody()) {
                o.write(body);
            }
        }
    }

    @Override
    public void close() {
        http.stop(0);
    }
}
