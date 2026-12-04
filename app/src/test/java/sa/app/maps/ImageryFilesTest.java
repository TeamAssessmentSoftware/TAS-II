package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks imagery files against the colors GDAL reads from the same files at the same points. */
class ImageryFilesTest {

    private static final Path DIR = Path.of("src/test/resources/imagery");

    private static JsonObject vectors() throws IOException {
        try (var in = new InputStreamReader(Files.newInputStream(DIR.resolve("imagery.json")), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(in).getAsJsonObject();
        }
    }

    // The color with alpha of the tile pixel over a point at a zoom level, or null where no tile is made.
    private static Integer tilePixel(ImageryFiles.Source s, int z, double lat, double lon) throws IOException {
        double n = 1 << z;
        double fx = (lon + 180) / 360 * n;
        double r = Math.toRadians(lat);
        double fy = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
        int x = (int) Math.floor(fx);
        int y = (int) Math.floor(fy);
        BufferedImage tile = s.tile(z, x, y);
        return tile == null ? null : tile.getRGB((int) ((fx - x) * 256), (int) ((fy - y) * 256));
    }

    private static void checkSamples(String name, ImageryFiles.Source s, JsonObject f, int z) throws IOException {
        for (JsonElement p : f.getAsJsonArray("samples")) {
            JsonObject q = p.getAsJsonObject();
            JsonArray rgb = q.getAsJsonArray("rgb");
            int want = rgb.get(0).getAsInt() << 16 | rgb.get(1).getAsInt() << 8 | rgb.get(2).getAsInt();
            boolean noData = f.has("nodata") && rgb.asList().stream()
                .allMatch(v -> v.getAsDouble() == f.get("nodata").getAsDouble());
            Integer got = tilePixel(s, z, q.get("lat").getAsDouble(), q.get("lon").getAsDouble());
            if (noData) {
                assertThat(got == null ? 0 : got >>> 24).as(name + " zoom " + z + " " + q).isZero();
            } else {
                assertThat(got).as(name + " zoom " + z + " " + q).isNotNull();
                assertThat(got >>> 24).as(name + " zoom " + z + " " + q).isEqualTo(255);
                assertThat(got & 0xFFFFFF).as(name + " zoom " + z + " " + q).isEqualTo(want);
            }
        }
    }

    @Test
    void everyFileShowsGdalsColorsWhereGdalReadsThem() throws IOException {
        JsonArray files = vectors().getAsJsonArray("files");
        assertThat(files).hasSize(6);
        for (JsonElement el : files) {
            JsonObject f = el.getAsJsonObject();
            String name = f.get("file").getAsString();
            try (ImageryFiles.Source s = ImageryFiles.open(DIR.resolve(name))) {
                assertThat(s.maxZoom()).as(name).isBetween(11, 16);
                checkSamples(name, s, f, s.maxZoom());
                if (s instanceof ImageryFiles.GeoTiff t && !f.has("nodata")) {
                    for (JsonElement p : f.getAsJsonArray("samples")) {
                        JsonObject q = p.getAsJsonObject();
                        JsonArray rgb = q.getAsJsonArray("rgb");
                        int want = rgb.get(0).getAsInt() << 16 | rgb.get(1).getAsInt() << 8 | rgb.get(2).getAsInt();
                        assertThat(t.rgbAt(q.get("lat").getAsDouble(), q.get("lon").getAsDouble())).as(name + " " + q)
                            .isEqualTo(want);
                    }
                }
            }
        }
    }

    @Test
    void zoomedOutTilesComeFromTheStoredOverviews() throws IOException {
        JsonObject f = vectors().getAsJsonArray("files").asList().stream().map(JsonElement::getAsJsonObject)
            .filter(o -> o.has("overviews")).findFirst().orElseThrow();
        try (ImageryFiles.Source s = ImageryFiles.open(DIR.resolve(f.get("file").getAsString()))) {
            ImageryFiles.GeoTiff t = (ImageryFiles.GeoTiff) s;
            JsonArray overviews = f.getAsJsonArray("overviews");
            assertThat(t.levelCount()).isEqualTo(1 + overviews.size());
            assertThat(t.level(1.0)[1]).isEqualTo(256);
            assertThat(t.level(2.5)[1]).isEqualTo(overviews.get(0).getAsJsonArray().get(0).getAsInt());
            assertThat(t.level(4.5)[1]).isEqualTo(overviews.get(1).getAsJsonArray().get(0).getAsInt());
            checkSamples(f.get("file").getAsString(), s, f, s.maxZoom() - 2);
        }
    }

    @Test
    void geoPackageTableNamesWithQuotesStillRead(@TempDir Path dir) throws Exception {
        JsonObject f = vectors().getAsJsonArray("files").asList().stream().map(JsonElement::getAsJsonObject)
            .filter(o -> o.get("file").getAsString().equals("tiles.gpkg")).findFirst().orElseThrow();
        Path copy = Files.copy(DIR.resolve("tiles.gpkg"), dir.resolve("quoted.gpkg"));
        try (java.sql.Connection db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + copy)) {
            String old;
            try (java.sql.Statement s = db.createStatement();
                 java.sql.ResultSet r = s.executeQuery("SELECT table_name FROM gpkg_contents WHERE data_type = 'tiles'")) {
                old = r.getString(1);
            }
            String renamed = "a\" WHERE 0 --";
            try (java.sql.Statement w = db.createStatement()) {
                w.execute("PRAGMA legacy_alter_table = ON");
                w.execute("ALTER TABLE \"" + old + "\" RENAME TO \"" + renamed.replace("\"", "\"\"") + "\"");
                for (String t : new String[] {"gpkg_contents", "gpkg_tile_matrix_set", "gpkg_tile_matrix"}) {
                    try (java.sql.PreparedStatement u = db.prepareStatement("UPDATE " + t
                        + " SET table_name = ? WHERE table_name = ?")) {
                        u.setString(1, renamed);
                        u.setString(2, old);
                        u.executeUpdate();
                    }
                }
            }
        }
        try (ImageryFiles.Source s = ImageryFiles.open(copy)) {
            checkSamples("quoted.gpkg", s, f, s.maxZoom());
        }
    }

    @Test
    void tilesAwayFromTheImageAreEmpty() throws IOException {
        try (ImageryFiles.Source s = ImageryFiles.open(DIR.resolve("geographic.tif"))) {
            assertThat(s.tile(10, 0, 0)).isNull();
            double[] b = s.bounds();
            assertThat(b[0]).isEqualTo(-77.10, Offset.offset(1e-9));
            assertThat(b[3]).isEqualTo(38.95, Offset.offset(1e-9));
        }
    }

    @Test
    void unsupportedFilesSayWhy(@TempDir Path dir) throws IOException {
        Path jp2 = Files.write(dir.resolve("photo.jp2"), new byte[10]);
        assertThatThrownBy(() -> ImageryFiles.open(jp2)).hasMessageContaining("JPEG 2000");
        Path txt = Files.write(dir.resolve("notes.txt"), new byte[10]);
        assertThatThrownBy(() -> ImageryFiles.open(txt)).isInstanceOf(IOException.class);
    }
}
