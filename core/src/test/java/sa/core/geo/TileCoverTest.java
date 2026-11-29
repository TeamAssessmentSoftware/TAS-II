package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

/** Checks the tiles found for areas and paths against shapely, pyproj and mercantile. */
class TileCoverTest {

    private static TileCover cover(JsonObject c) {
        List<GeoPoint> pts = new ArrayList<>();
        for (JsonElement p : c.getAsJsonArray("points")) {
            pts.add(GeoPoint.of(p.getAsJsonArray().get(0).getAsDouble(), p.getAsJsonArray().get(1).getAsDouble()));
        }
        return "area".equals(c.get("kind").getAsString()) ? TileCover.area(pts)
            : TileCover.path(pts, c.get("width").getAsDouble());
    }

    @Test
    void touchesTheTilesShapelyFinds() {
        List<JsonElement> cases = Vectors.load("tilecover.json").getAsJsonArray("cases").asList();
        assertThat(cases).hasSize(7);
        for (JsonElement el : cases) {
            JsonObject c = el.getAsJsonObject();
            TileCover cover = cover(c);
            for (Map.Entry<String, JsonElement> zoom : c.getAsJsonObject("tiles").entrySet()) {
                int z = Integer.parseInt(zoom.getKey());
                Set<String> want = new TreeSet<>();
                zoom.getValue().getAsJsonArray().forEach(t -> want.add(t.getAsJsonArray().get(0).getAsInt() + ","
                    + t.getAsJsonArray().get(1).getAsInt()));
                Set<String> got = new TreeSet<>();
                assertThat(cover.forEach(z, (x, y) -> got.add(x + "," + y))).isTrue();
                assertThat(got).as(c.get("name").getAsString() + " at zoom " + z).isEqualTo(want);
                assertThat(cover.count(z)).as(c.get("name").getAsString() + " count at zoom " + z).isEqualTo(want.size());
            }
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(5)
    void countsMillionsOfTilesWithoutListingThem() {
        TileCover c = TileCover.area(List.of(GeoPoint.of(39, -78), GeoPoint.of(39, -77), GeoPoint.of(38, -77),
            GeoPoint.of(38, -78)));
        // A box of whole degrees is a rectangle on Web Mercator, so its tiles are every row by every column it spans.
        double r = 6378137.0;
        double size = 2 * Math.PI * r / (1 << 20);
        long north = (long) Math.floor((Math.PI * r - Math.log(Math.tan(Math.PI / 4 + Math.toRadians(39) / 2)) * r) / size);
        long south = (long) Math.floor((Math.PI * r - Math.log(Math.tan(Math.PI / 4 + Math.toRadians(38) / 2)) * r) / size);
        long west = (long) Math.floor((Math.toRadians(-78) * r + Math.PI * r) / size);
        long east = (long) Math.floor((Math.toRadians(-77) * r + Math.PI * r) / size);
        assertThat(c.count(20)).isEqualTo((south - north + 1) * (east - west + 1)).isGreaterThan(10_000_000);
    }

    @Test
    void aWalkCanBeStopped() {
        TileCover c = TileCover.area(List.of(GeoPoint.of(39, -78), GeoPoint.of(39, -76), GeoPoint.of(38, -76),
            GeoPoint.of(38, -78)));
        int[] seen = {0};
        assertThat(c.forEach(12, (x, y) -> ++seen[0] < 5)).isFalse();
        assertThat(seen[0]).isEqualTo(5);
    }

    @Test
    void boundsRunPastTheDateLine() {
        double[] b = TileCover.area(List.of(GeoPoint.of(-16.6, 179.6), GeoPoint.of(-16.5, -179.7),
            GeoPoint.of(-17.2, -179.8), GeoPoint.of(-17.4, 179.7))).bounds();
        assertThat(b[0]).isLessThan(180);
        assertThat(b[2]).isGreaterThan(180);
        assertThat(b[1]).isLessThan(b[3]);
    }

    @Test
    void shapesThatCannotBeCoveredAreRefused() {
        assertThatThrownBy(() -> TileCover.area(List.of(GeoPoint.of(1, 1), GeoPoint.of(2, 2))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TileCover.path(List.of(GeoPoint.of(1, 1), GeoPoint.of(2, 2)), 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TileCover.area(List.of(GeoPoint.of(80, 0), GeoPoint.of(80, 120),
            GeoPoint.of(80, -120)))).as("around the pole").isInstanceOf(IllegalArgumentException.class);
    }
}
