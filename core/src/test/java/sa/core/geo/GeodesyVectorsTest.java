package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

class GeodesyVectorsTest {

    private static final JsonObject V = Vectors.load("coords.json");

    @Test
    void inverseMatchesGeographicLib() {
        int checked = 0;
        for (JsonElement el : V.getAsJsonArray("geodesics")) {
            JsonObject g = el.getAsJsonObject();
            JsonArray a = g.getAsJsonArray("from");
            JsonArray b = g.getAsJsonArray("to");
            double expected = g.get("distance").getAsDouble();
            Geodesy.Inverse r = Geodesy.inverse(a.get(0).getAsDouble(), a.get(1).getAsDouble(),
                b.get(0).getAsDouble(), b.get(1).getAsDouble());
            if (expected > 19_900_000) {
                // nearly antipodal: Vincenty falls back to a sphere, only roughly right
                assertThat(r.distanceMetres()).isCloseTo(expected, within(expected * 0.005));
                continue;
            }
            assertThat(r.distanceMetres()).as(g.toString()).isCloseTo(expected, within(1e-3));
            assertThat(angleDiff(r.initialBearing(), g.get("azimuth1").getAsDouble())).as(g.toString())
                .isCloseTo(0.0, within(1e-7));
            assertThat(angleDiff(r.finalBearing(), g.get("azimuth2").getAsDouble())).as(g.toString())
                .isCloseTo(0.0, within(1e-7));
            checked++;
        }
        assertThat(checked).isGreaterThan(180);
    }

    @Test
    void directMatchesGeographicLib() {
        for (JsonElement el : V.getAsJsonArray("geodesics")) {
            JsonObject g = el.getAsJsonObject();
            JsonArray a = g.getAsJsonArray("from");
            if (g.get("distance").getAsDouble() > 19_900_000) {
                continue;
            }
            GeoPoint p = Geodesy.direct(GeoPoint.of(a.get(0).getAsDouble(), a.get(1).getAsDouble()),
                g.get("azimuth1").getAsDouble(), g.get("distance").getAsDouble());
            JsonObject d = g.getAsJsonObject("direct");
            assertThat(p.latitude()).as(g.toString()).isCloseTo(d.get("lat").getAsDouble(), within(1e-8));
            assertThat(GeoPoint.normalizeLongitude(p.longitude() - d.get("lon").getAsDouble()))
                .as(g.toString()).isCloseTo(0.0, within(1e-8));
        }
    }

    @Test
    void ecefRoundTrips() {
        double[][] cases = {{0, 0, 0}, {45, 90, 1000}, {-89.999, 10, -50}, {90, 0, 0}, {12.5, -170, 8848}};
        for (double[] c : cases) {
            GeoPoint back = Ecef.toGeodetic(Ecef.fromGeodetic(c[0], c[1], c[2]));
            assertThat(back.latitude()).isCloseTo(c[0], within(1e-10));
            assertThat(back.heightHae()).isCloseTo(c[2], within(1e-4));
            if (Math.abs(c[0]) < 90) {
                assertThat(back.longitude()).isCloseTo(c[1], within(1e-10));
            }
        }
    }

    private static double angleDiff(double a, double b) {
        double d = (a - b) % 360;
        if (d > 180) {
            d -= 360;
        } else if (d < -180) {
            d += 360;
        }
        return d;
    }
}
