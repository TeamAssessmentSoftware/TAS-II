package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

/** Checks rhumb lines against GeographicLib's RhumbSolve. */
class RhumbTest {

    @Test
    void matchesRhumbSolve() throws IOException {
        JsonNode cases;
        try (InputStream in = RhumbTest.class.getResourceAsStream("/vectors/rhumb.json")) {
            cases = new ObjectMapper().readTree(in).get("cases");
        }
        assertThat(cases.size()).isGreaterThan(200);
        for (JsonNode c : cases) {
            GeoPoint end = Rhumb.direct(GeoPoint.of(c.get("lat1").asDouble(), c.get("lon1").asDouble()),
                c.get("azi").asDouble(), c.get("s").asDouble());
            String what = c.toString();
            assertThat(end).as(what).isNotNull();
            assertThat(end.latitude()).as(what).isCloseTo(c.get("lat2").asDouble(), within(1e-9));
            double dlon = GeoPoint.normalizeLongitude(end.longitude() - c.get("lon2").asDouble());
            assertThat(dlon).as(what).isCloseTo(0, within(1e-9));
        }
    }

    @Test
    void aLinePastThePoleHasNoEnd() {
        assertThat(Rhumb.direct(GeoPoint.of(89.99, 0), 0, 5000)).isNull();
    }
}
