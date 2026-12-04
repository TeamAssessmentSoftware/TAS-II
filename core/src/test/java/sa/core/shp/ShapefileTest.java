package sa.core.shp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

/** Tests shapefile reading against GDAL's reading of the same files in WGS 84. */
class ShapefileTest {

    @ParameterizedTest
    @CsvSource({"points, 1e-9", "lines, 1e-9", "areas, 1e-9", "utm, 1e-7"})
    void readsAsGdalDoes(String layer, double tolerance) throws IOException, URISyntaxException {
        Path shp = Path.of(ShapefileTest.class.getResource("/import/" + layer + ".shp").toURI());
        List<Kml.Feature> actual = Shapefile.read(shp);
        JsonArray expected;
        try (InputStream in = ShapefileTest.class.getResourceAsStream("/import/shp-" + layer + ".json")) {
            expected = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonArray();
        }
        assertThat(actual).hasSize(expected.size());
        for (int i = 0; i < actual.size(); i++) {
            JsonObject e = expected.get(i).getAsJsonObject();
            Kml.Feature f = actual.get(i);
            assertThat(f.geometry().name()).as("kind %d", i).isEqualTo(e.get("kind").getAsString());
            JsonElement name = e.get("name");
            assertThat(f.name()).as("name %d", i).isEqualTo(name == null || name.isJsonNull() ? null : name.getAsString());
            JsonArray pts = e.getAsJsonArray("points");
            assertThat(f.points()).as("points %d", i).hasSize(pts.size());
            for (int k = 0; k < pts.size(); k++) {
                GeoPoint g = f.points().get(k);
                assertThat(g.latitude()).isCloseTo(pts.get(k).getAsJsonArray().get(0).getAsDouble(), within(tolerance));
                assertThat(g.longitude()).isCloseTo(pts.get(k).getAsJsonArray().get(1).getAsDouble(), within(tolerance));
            }
        }
    }
}
