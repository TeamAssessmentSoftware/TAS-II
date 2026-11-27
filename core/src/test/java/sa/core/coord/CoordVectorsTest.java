package sa.core.coord;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;
import sa.core.geo.GeoPoint;

class CoordVectorsTest {

    private static final JsonObject V = Vectors.load("coords.json");

    @Test
    void mgrsMatchesGeotrans() {
        List<String> wrong = new ArrayList<>();
        for (JsonElement el : V.getAsJsonArray("points")) {
            JsonObject p = el.getAsJsonObject();
            String ours = Mgrs.format(p.get("lat").getAsDouble(), p.get("lon").getAsDouble(), 5).replace(" ", "");
            // GEOTRANS pads one-digit zones with a zero; TAK clients do not
            String ref = p.get("mgrs").getAsString().replaceFirst("^0", "");
            if (!ours.equals(ref)) {
                wrong.add(p.get("lat") + "," + p.get("lon") + " ours " + ours + " ref " + ref);
            }
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    void utmMatchesProjToAMillimetre() {
        for (JsonElement el : V.getAsJsonArray("points")) {
            JsonObject p = el.getAsJsonObject();
            if (!p.has("utm")) {
                continue;
            }
            JsonObject u = p.getAsJsonObject("utm");
            Utm.Coordinate c = Utm.fromGeodetic(p.get("lat").getAsDouble(), p.get("lon").getAsDouble(),
                u.get("zone").getAsInt());
            assertThat(c.easting()).as("easting %s", p).isCloseTo(u.get("easting").getAsDouble(), within(1e-3));
            assertThat(c.northing()).as("northing %s", p).isCloseTo(u.get("northing").getAsDouble(), within(1e-3));
            GeoPoint back = Utm.toGeodetic(c);
            assertThat(back.latitude()).isCloseTo(p.get("lat").getAsDouble(), within(1e-8));
            assertThat(GeoPoint.normalizeLongitude(back.longitude() - p.get("lon").getAsDouble()))
                .isCloseTo(0.0, within(1e-8));
        }
    }

    @Test
    void mgrsParseGivesTheGridCentre() {
        for (JsonElement el : V.getAsJsonArray("points")) {
            JsonObject p = el.getAsJsonObject();
            JsonObject sw = p.getAsJsonObject("mgrsSouthWest");
            GeoPoint ours = Mgrs.parse(p.get("mgrs").getAsString());
            // one metre is about 1e-5 degrees; allow for the reference's own float noise
            assertThat(ours.latitude()).as(p.toString()).isCloseTo(sw.get("lat").getAsDouble(), within(2e-6));
            double dLon = GeoPoint.normalizeLongitude(ours.longitude() - sw.get("lon").getAsDouble());
            if (Math.abs(ours.latitude()) < 89.9) {
                assertThat(dLon).as(p.toString()).isCloseTo(0.0, within(2e-5));
            }
        }
    }

    @Test
    void mgrsAcceptsSpacesAndLowerPrecision() {
        GeoPoint full = Mgrs.parse("18S UJ 23478 06483");
        GeoPoint packed = Mgrs.parse("18suj2347806483");
        assertThat(packed.latitude()).isEqualTo(full.latitude());
        GeoPoint tenMetre = Mgrs.parse("18SUJ23470648");
        assertThat(tenMetre.latitude()).isCloseTo(full.latitude(), within(1e-3));
        assertThat(Mgrs.format(38.8895, -77.0353, 3)).isEqualTo("18S UJ 234 064");
        assertThat(Mgrs.format(38.8895, -77.0353, 0)).isEqualTo("18S UJ");
    }
}
