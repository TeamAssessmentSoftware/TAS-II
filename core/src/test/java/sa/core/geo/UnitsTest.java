package sa.core.geo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

class UnitsTest {

    @AfterEach
    void reset() {
        Units.set(Units.Range.METRIC, Units.Bearing.DEGREES);
        Units.set(Units.North.TRUE, Units.Altitude.METERS, Units.Speed.KMH);
    }

    @Test
    void gridConvergenceMatchesProj() {
        for (JsonElement e : Vectors.load("convergence.json").getAsJsonArray("points")) {
            JsonObject p = e.getAsJsonObject();
            double lat = p.get("lat").getAsDouble();
            double lon = p.get("lon").getAsDouble();
            assertEquals(p.get("convergence").getAsDouble(), Units.gridConvergence(lat, lon), 0.01, lat + "," + lon);
        }
    }

    @Test
    void bearingFollowsTheNorthReference() {
        GeoPoint at = GeoPoint.of(0, 120);
        assertEquals("090°T", Units.bearing(90, at, false));
        Units.set(Units.North.MAGNETIC, Units.Altitude.METERS, Units.Speed.KMH);
        double d = MagneticModel.declination(0, 120);
        assertEquals(String.format(java.util.Locale.ROOT, "%.1f°M", 90 - d), Units.bearing(90, at, true));
        Units.set(Units.Range.METRIC, Units.Bearing.MILS);
        Units.set(Units.North.GRID, Units.Altitude.FEET, Units.Speed.KNOTS);
        assertEquals("1600 mils G", Units.bearing(90, GeoPoint.of(0, 123), false));
        assertEquals("328 ft", Units.height(100));
        assertEquals("19.4 kn", Units.speed(10));
    }
}
