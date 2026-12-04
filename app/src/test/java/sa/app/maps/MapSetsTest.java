package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.core.geo.GeoPoint;
import sa.core.geo.TileCover;
import sa.engine.ImagerySource;

/** Checks Map Set Builder's tile addresses against mercantile, its offline rules, and builds against a local server. */
class MapSetsTest {

    private static final Path DIR = Path.of("src/test/resources/mapset");
    private static final Pattern TILE = Pattern.compile("^/t/(\\d+)/(\\d+)/(\\d+)\\.png$");

    // Four numbers after a query key, such as a bounding box.
    private static double[] numbers(String url, String key) {
        Matcher m = Pattern.compile("[?&]" + key + "=([^&]+)").matcher(url);
        assertThat(m.find()).as(key + " in " + url).isTrue();
        String[] p = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8).split(",");
        return new double[] {Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]),
            Double.parseDouble(p[3])};
    }

    @Test
    void tileAddressesMatchMercantile() throws IOException {
        JsonObject v = JsonParser.parseString(Files.readString(DIR.resolve("tiles.json"))).getAsJsonObject();
        for (JsonElement el : v.getAsJsonArray("tiles")) {
            JsonObject t = el.getAsJsonObject();
            int z = t.get("z").getAsInt();
            int x = t.get("x").getAsInt();
            int y = t.get("y").getAsInt();
            double[] want = new double[4];
            for (int i = 0; i < 4; i++) {
                want[i] = t.getAsJsonArray("bbox").get(i).getAsDouble();
            }
            String xyz = MapSets.xyz("https://h/{z}/{x}/{y}/{-y}?b={bbox-epsg-3857}&m={minimumX},{minimumY},{maximumX},"
                + "{maximumY}", z, x, y);
            assertThat(xyz).startsWith("https://h/" + z + "/" + x + "/" + y + "/" + t.get("tmsY").getAsInt() + "?b=");
            String wms = MapSets.wms(new ImagerySource.Wms("n", "https://w/wms?map=a", "L1,L2", "image/jpeg", Map.of(),
                18, "", 0), z, x, y);
            assertThat(wms).startsWith("https://w/wms?map=a&SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap")
                .contains("&CRS=EPSG:3857", "&LAYERS=L1%2CL2", "&FORMAT=image%2Fjpeg", "&WIDTH=256&HEIGHT=256");
            for (double[] got : List.of(numbers(xyz, "b"), numbers(xyz, "m"), numbers(wms, "BBOX"))) {
                for (int i = 0; i < 4; i++) {
                    assertThat(got[i]).as(z + "/" + x + "/" + y + " box " + i).isCloseTo(want[i], within(1e-6));
                }
            }
            assertThat(MapSets.wmts(new ImagerySource.Wmts("n", "https://t/{TileMatrixSet}/{tilematrix}/{TileRow}/"
                + "{TileCol}.png", "lay", "", "GoogleMapsCompatible", "image/png", false, Map.of(), 18, "", 0), z, x, y))
                .isEqualTo("https://t/GoogleMapsCompatible/" + z + "/" + y + "/" + x + ".png");
            assertThat(MapSets.wmts(new ImagerySource.Wmts("n", "https://t/wmts", "lay", "dark", "WebMercator",
                "image/png", false, Map.of(), 18, "", 0), z, x, y)).startsWith("https://t/wmts?SERVICE=WMTS&REQUEST=GetTile")
                .contains("&LAYER=lay&STYLE=dark&TILEMATRIXSET=WebMercator&TILEMATRIX=" + z + "&TILEROW=" + y + "&TILECOL="
                    + x + "&");
        }
    }

    @Test
    void mapsWhoseTermsForbidOfflineUseCannotBeSaved() {
        assertThat(MapSets.forbids("https://a.tile.openstreetmap.org/{z}/{x}/{y}.png")).isTrue();
        assertThat(MapSets.forbids("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"
            + "{z}/{y}/{x}")).isTrue();
        assertThat(MapSets.forbids("https://tiles.versatiles.org/tiles/satellite/{z}/{x}/{y}")).isTrue();
        assertThat(MapSets.forbids("https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/"
            + "{z}/{y}/{x}")).isFalse();
        assertThat(MapSets.forbids("https://maps.notopenstreetmap.org/{z}/{x}/{y}.png")).isFalse();
        MapCatalog.Entry osm = MapCatalog.entry("osm");
        assertThat(MapSets.choice("osm", osm.name(), xyz(osm.spec().get("url").getAsString())).allowed()).isFalse();
        MapCatalog.Entry usgs = MapCatalog.entry("usgsImagery");
        assertThat(MapSets.choice("usgsImagery", usgs.name(), xyz(usgs.spec().get("url").getAsString())).allowed())
            .isTrue();
        assertThat(MapSets.choice("usgs-naip-plus", "USGS NAIP Plus", new ImagerySource.Wms("USGS NAIP Plus",
            "https://imagery.nationalmap.gov/arcgis/services/USGSNAIPPlus/ImageServer/WMSServer", "USGSNAIPPlus",
            "image/png", Map.of(), 18, "USGS", 0)).allowed()).isTrue();
        assertThat(MapSets.choice("custom:Mine:1", "Mine", xyz("https://tiles.example.org/{z}/{x}/{y}.png")).allowed())
            .isTrue();
        assertThat(MapSets.choice("custom:Copy:2", "Copy", xyz("https://b.tile.openstreetmap.org/{z}/{x}/{y}.png"))
            .allowed()).as("a catalog map added again by hand").isFalse();
        assertThat(MapSets.choice("custom:File:3", "File", xyz("http://127.0.0.1:4567/tiles/img1/{z}/{x}/{y}.png")))
            .as("a layer drawn from a local file").isNull();
        assertThat(MapSets.choice("bingAerial", "Bing Aerial", new ImagerySource.Bing("Bing Aerial", "key", "Aerial"))
            .allowed()).isFalse();
        assertThat(MapSets.choice("custom:Geo:4", "Geo", new ImagerySource.UrlTemplate("Geo",
            "https://tiles.example.org/{z}/{x}/{y}.png", Map.of(), 0, 18, 256, true, "", 0)).refusal())
            .contains("geographic");
    }

    private static ImagerySource.UrlTemplate xyz(String url) {
        return new ImagerySource.UrlTemplate("n", url, Map.of(), 0, 18, 256, false, "", 0);
    }

    // A tile server on loopback that answers 404, 503 once, an HTML page, or a small PNG unique to each tile.
    private static final class Server implements AutoCloseable {
        final HttpServer http;
        final Map<String, byte[]> served = new ConcurrentHashMap<>();
        final Map<String, AtomicInteger> asked = new ConcurrentHashMap<>();
        final Map<String, String> headers = new ConcurrentHashMap<>();
        volatile String busyOnce;
        volatile String broken;
        volatile int missingTop = -1;

        Server() throws IOException {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16);
            http.createContext("/t/", x -> {
                try (x) {
                    Matcher m = TILE.matcher(x.getRequestURI().getPath());
                    if (!m.matches()) {
                        x.sendResponseHeaders(400, -1);
                        return;
                    }
                    String key = m.group(1) + "/" + m.group(2) + "/" + m.group(3);
                    asked.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
                    headers.put("X-Test", String.valueOf(x.getRequestHeaders().getFirst("X-Test")));
                    headers.put("User-Agent", String.valueOf(x.getRequestHeaders().getFirst("User-Agent")));
                    int z = Integer.parseInt(m.group(1));
                    int tx = Integer.parseInt(m.group(2));
                    int ty = Integer.parseInt(m.group(3));
                    if (z == missingTop && (tx + ty) % 3 == 0) {
                        x.sendResponseHeaders(404, -1);
                        return;
                    }
                    if (key.equals(busyOnce)) {
                        busyOnce = null;
                        x.getResponseHeaders().set("Retry-After", "1");
                        x.sendResponseHeaders(503, -1);
                        return;
                    }
                    byte[] body = key.equals(broken) ? "<html>busy</html>".getBytes(StandardCharsets.UTF_8) : png(z, tx, ty);
                    if (!key.equals(broken)) {
                        served.put(key, body);
                    }
                    x.sendResponseHeaders(200, body.length);
                    try (OutputStream o = x.getResponseBody()) {
                        o.write(body);
                    }
                }
            });
            http.start();
        }

        String base() {
            return "http://127.0.0.1:" + http.getAddress().getPort() + "/t/";
        }

        static byte[] png(int z, int x, int y) throws IOException {
            BufferedImage img = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
            img.setRGB(0, 0, z * 9);
            img.setRGB(1, 0, x & 0xFFFFFF);
            img.setRGB(0, 1, y & 0xFFFFFF);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        }

        @Override
        public void close() {
            http.stop(0);
        }
    }

    private static TileCover area() {
        return TileCover.area(List.of(GeoPoint.of(38.91, -77.06), GeoPoint.of(38.91, -77.03), GeoPoint.of(38.89, -77.03),
            GeoPoint.of(38.89, -77.06)));
    }

    @Test
    void aBuildSavesEachTileOnceRetriesBusyRepliesAndResumes(@TempDir Path dir) throws Exception {
        try (Server server = new Server()) {
            TileCover area = area();
            String base = server.base();
            MapSets.Choice c = new MapSets.Choice("Test Map", (z, x, y) -> base + z + "/" + x + "/" + y + ".png",
                Map.of("X-Test", "yes"), 0, 19, "Test credit", false, null);
            long total = 0;
            for (int z = 12; z <= 15; z++) {
                total += area.count(z);
            }
            // The first tile at zoom 14 is busy once, the first at zoom 13 answers with a web page, and a third of zoom 15 is missing.
            int[] busy = new int[2];
            area.forEach(14, (x, y) -> {
                busy[0] = x;
                busy[1] = y;
                return false;
            });
            String busyKey = "14/" + busy[0] + "/" + busy[1];
            server.busyOnce = busyKey;
            area.forEach(13, (x, y) -> {
                server.broken = "13/" + x + "/" + y;
                return false;
            });
            server.missingTop = 15;
            long[] missing = {0};
            area.forEach(15, (x, y) -> {
                if ((x + y) % 3 == 0) {
                    missing[0]++;
                }
                return true;
            });

            Path folder = dir.resolve("Test Set");
            MapSets.Result r = MapSets.build(new MapSets.Plan(area, List.of(c), 12, 15, folder), p -> { }, () -> false);
            assertThat(r.stopped()).isFalse();
            assertThat(r.missing()).isEqualTo(missing[0]);
            assertThat(r.failed()).as("the HTML page").isEqualTo(1);
            assertThat(r.saved()).isEqualTo(total - missing[0] - 1);
            assertThat(r.imagery()).containsExactly(MapSets.file(folder, c));
            assertThat(server.asked.get(busyKey).get()).as("asked again after the busy reply").isEqualTo(2);
            assertThat(server.served).containsKey(busyKey);
            assertThat(server.headers.get("X-Test")).isEqualTo("yes");
            assertThat(server.headers.get("User-Agent")).startsWith("TAS-II/");

            Path file = MapSets.file(folder, c);
            try (ImageryFiles.SqliteTiles t = new ImageryFiles.SqliteTiles(file, false)) {
                assertThat(t.minZoom()).isEqualTo(12);
                assertThat(t.maxZoom()).isEqualTo(15);
                int[] gap = new int[2];
                area.forEach(15, (x, y) -> {
                    gap[0] = x;
                    gap[1] = y;
                    return (x + y) % 3 != 0;
                });
                assertThat(t.tile(15, gap[0], gap[1])).as("a missing tile inside the area falls back to coarser ones")
                    .isNull();
                assertThat(t.tile(15, gap[0] + 40, gap[1])).as("a tile away from the area lets the maps below show")
                    .isSameAs(TileServer.CLEAR);
                for (Map.Entry<String, byte[]> e : server.served.entrySet()) {
                    String[] k = e.getKey().split("/");
                    assertThat(t.stored(Integer.parseInt(k[0]), Integer.parseInt(k[1]), Integer.parseInt(k[2])))
                        .as(e.getKey()).isEqualTo(e.getValue());
                }
            }
            Map<String, String> meta = new HashMap<>();
            try (Connection db = new org.sqlite.SQLiteConfig().createConnection("jdbc:sqlite:" + file);
                 Statement s = db.createStatement();
                 ResultSet rs = s.executeQuery("SELECT name, value FROM metadata")) {
                while (rs.next()) {
                    meta.put(rs.getString(1), rs.getString(2));
                }
            }
            assertThat(meta).containsEntry("name", "Test Map").containsEntry("format", "png")
                .containsEntry("attribution", "Test credit").containsEntry("minzoom", "12").containsEntry("maxzoom", "15")
                .doesNotContainKey("encoding");
            String[] b = meta.get("bounds").split(",");
            assertThat(Double.parseDouble(b[0])).isCloseTo(-77.06, within(1e-6));
            assertThat(Double.parseDouble(b[3])).isCloseTo(38.91, within(1e-6));

            Map<String, Integer> before = new HashMap<>();
            server.asked.forEach((k, n) -> before.put(k, n.get()));
            MapSets.Result again = MapSets.build(new MapSets.Plan(area, List.of(c), 12, 15, folder), p -> { }, () -> false);
            assertThat(again.saved()).as("only the HTML tile is fetched and fails again").isZero();
            assertThat(again.had()).isEqualTo(r.saved());
            for (String k : server.served.keySet()) {
                assertThat(server.asked.get(k).get()).as("not fetched again: " + k).isEqualTo(before.get(k));
            }
        }
    }

    @Test
    void stoppingKeepsWhatWasSaved(@TempDir Path dir) throws Exception {
        try (Server server = new Server()) {
            TileCover area = area();
            String base = server.base();
            MapSets.Choice c = new MapSets.Choice("Stop Map", (z, x, y) -> base + z + "/" + x + "/" + y + ".png",
                Map.of(), 0, 19, "", false, null);
            AtomicInteger checks = new AtomicInteger();
            MapSets.Result r = MapSets.build(new MapSets.Plan(area, List.of(c), 12, 16, dir.resolve("Stopped")),
                p -> { }, () -> checks.incrementAndGet() > 6);
            assertThat(r.stopped()).isTrue();
            long total = 0;
            for (int z = 12; z <= 16; z++) {
                total += area.count(z);
            }
            assertThat(r.saved()).isPositive().isLessThan(total);
            try (ImageryFiles.SqliteTiles t = new ImageryFiles.SqliteTiles(MapSets.file(dir.resolve("Stopped"), c), false)) {
                assertThat(t.minZoom()).isEqualTo(12);
            }
        }
    }

    @Test
    void terrainHeightsLoadAsAnElevationModel(@TempDir Path dir) throws Exception {
        // Terrarium stores height plus 32768 meters as red times 256, plus green, plus blue over 256.
        BufferedImage img = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 256; y++) {
            for (int x = 0; x < 256; x++) {
                img.setRGB(x, y, 132 << 16 | 210 << 8 | 128);
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(img, "png", png);
        Path file = dir.resolve("Terrain heights.mbtiles");
        try (MbTilesWriter w = new MbTilesWriter(file, MapSets.HEIGHTS, "credit", true)) {
            w.put(12, 1171, 1566, png.toByteArray());
            w.finish(new double[] {-77.1, 38.8, -77.0, 38.9});
        }
        ElevationFiles files = new ElevationFiles();
        assertThat(files.load(file)).isZero();
        assertThat(files.models()).singleElement().matches(ElevationFiles.Model::isTiles);
        byte[] stored = files.heightTile(12, 1171, 1566);
        assertThat(stored).isEqualTo(png.toByteArray());
        assertThat(files.heightTile(12, 1171, 1567)).isNull();
        float[] heights = Elevation.decode(ImageIO.read(new java.io.ByteArrayInputStream(stored)));
        assertThat(heights[128 * 256 + 128]).isEqualTo(1234.5f);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ImageryFiles.open(file))
            .hasMessageContaining("terrain heights");
        files.unload(files.models().get(0));
        assertThat(files.models()).isEmpty();
    }
}
