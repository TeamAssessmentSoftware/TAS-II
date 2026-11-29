package sa.core.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.geo.GeoPoint;
import sa.core.gnss.NmeaLog;
import sa.core.gpx.Gpx;
import sa.core.kml.Kml;

/** Tests GPX, CSV and NMEA imports against GDAL's and pynmea2's reading of the same files. */
class ImportFormatsTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = ImportFormatsTest.class.getResourceAsStream("/import/" + name)) {
            return in.readAllBytes();
        }
    }

    private static void matches(List<Kml.Feature> actual, String expectedJson) throws IOException {
        JsonArray expected = JsonParser.parseString(new String(resource(expectedJson), StandardCharsets.UTF_8))
            .getAsJsonArray();
        assertThat(actual).hasSize(expected.size());
        for (int i = 0; i < actual.size(); i++) {
            JsonObject e = expected.get(i).getAsJsonObject();
            Kml.Feature f = actual.get(i);
            assertThat(f.geometry().name()).as("kind %d", i).isEqualTo(e.get("kind").getAsString());
            assertThat(f.name()).as("name %d", i).isEqualTo(text(e.get("name")));
            assertThat(f.description()).as("description %d", i).isEqualTo(text(e.get("description")));
            JsonArray pts = e.getAsJsonArray("points");
            assertThat(f.points()).as("points %d", i).hasSize(pts.size());
            for (int k = 0; k < pts.size(); k++) {
                JsonArray p = pts.get(k).getAsJsonArray();
                GeoPoint g = f.points().get(k);
                assertThat(g.latitude()).isCloseTo(p.get(0).getAsDouble(), within(1e-9));
                assertThat(g.longitude()).isCloseTo(p.get(1).getAsDouble(), within(1e-9));
                if (p.get(2).isJsonNull()) {
                    assertThat(g.hasHeight()).as("height %d.%d", i, k).isFalse();
                } else {
                    assertThat(g.heightHae()).isCloseTo(p.get(2).getAsDouble(), within(1e-9));
                }
            }
        }
    }

    private static String text(JsonElement e) {
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    @Test
    void gpxReadsAsGdalDoes() throws IOException {
        matches(Gpx.read(resource("sample.gpx")), "gpx.json");
    }

    @Test
    void csvReadsAsGdalDoes() throws IOException {
        matches(Csv.read(new String(resource("sample.csv"), StandardCharsets.UTF_8)), "csv.json");
    }

    @Test
    void nmeaLogReadsAsPynmea2Does() throws IOException {
        matches(NmeaLog.read(new String(resource("sample.nmea"), StandardCharsets.US_ASCII), "sample"), "nmea.json");
    }

    @Test
    void gpxWrittenReadsBack() throws IOException {
        List<Kml.Feature> features = Gpx.read(resource("sample.gpx"));
        String gpx = Gpx.write("test", features, "test", Instant.parse("2026-11-28T00:00:00Z"));
        assertThat(Gpx.read(gpx.getBytes(StandardCharsets.UTF_8))).isEqualTo(features);
    }

    @Test
    void csvWrittenReadsBack() throws IOException {
        List<Kml.Feature> features = new java.util.ArrayList<>(Gpx.read(resource("sample.gpx")));
        features.add(new Kml.Feature("Area, \"quoted\"", "two\nlines", null, Kml.Geometry.POLYGON,
            List.of(new GeoPoint(1, 2, Double.NaN), new GeoPoint(1, 3, Double.NaN), new GeoPoint(2, 3, Double.NaN)),
            Kml.Style.NONE));
        List<Kml.Feature> back = Csv.read(Csv.write(features));
        assertThat(back).hasSameSizeAs(features);
        for (int i = 0; i < back.size(); i++) {
            assertThat(back.get(i).name()).isEqualTo(features.get(i).name());
            assertThat(back.get(i).description()).isEqualTo(features.get(i).description());
            assertThat(back.get(i).geometry()).isEqualTo(features.get(i).geometry());
            assertThat(back.get(i).points()).hasSameSizeAs(features.get(i).points());
        }
    }
}
