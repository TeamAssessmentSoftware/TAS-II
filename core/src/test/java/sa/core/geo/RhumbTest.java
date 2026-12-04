package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

/** Checks rhumb lines against GeographicLib's RhumbSolve. */
class RhumbTest {

    @Test
    void matchesRhumbSolve() {
        JsonArray cases = Vectors.load("rhumb.json").getAsJsonArray("cases");
        assertThat(cases.size()).isGreaterThan(200);
        for (JsonElement el : cases) {
            JsonObject c = el.getAsJsonObject();
            GeoPoint end = Rhumb.direct(GeoPoint.of(c.get("lat1").getAsDouble(), c.get("lon1").getAsDouble()),
                c.get("azi").getAsDouble(), c.get("s").getAsDouble());
            String what = c.toString();
            assertThat(end).as(what).isNotNull();
            assertThat(end.latitude()).as(what).isCloseTo(c.get("lat2").getAsDouble(), within(1e-9));
            double dlon = GeoPoint.normalizeLongitude(end.longitude() - c.get("lon2").getAsDouble());
            assertThat(dlon).as(what).isCloseTo(0, within(1e-9));
        }
    }

    @Test
    void aLinePastThePoleHasNoEnd() {
        assertThat(Rhumb.direct(GeoPoint.of(89.99, 0), 0, 5000)).isNull();
    }
}
