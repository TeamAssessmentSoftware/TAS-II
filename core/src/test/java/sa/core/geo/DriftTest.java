package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests moving a point on a heading and along a route. */
class DriftTest {

    private static final List<GeoPoint> ROUTE = List.of(GeoPoint.of(47.0, -122.0), GeoPoint.of(47.01, -122.0),
        GeoPoint.of(47.01, -121.98));

    private static double length(GeoPoint from, List<GeoPoint> pts, int upTo, GeoPoint end) {
        double total = 0;
        GeoPoint at = from;
        for (int i = 0; i < upTo; i++) {
            total += Geodesy.inverse(at, pts.get(i)).distanceMeters();
            at = pts.get(i);
        }
        return total + Geodesy.inverse(at, end).distanceMeters();
    }

    @Test
    void aHeadingFollowsTheRhumbLine() {
        Drift.Step s = Drift.heading(GeoPoint.of(47, -122), 75, 5000);
        assertThat(s.at()).isEqualTo(Rhumb.direct(GeoPoint.of(47, -122), 75, 5000));
        assertThat(s.course()).isEqualTo(75.0);
        assertThat(s.stopped()).isFalse();
    }

    @Test
    void aRouteIsFollowedLegByLegForTheWholeDistance() {
        GeoPoint start = GeoPoint.of(46.995, -122.0);
        double first = Geodesy.inverse(start, ROUTE.get(0)).distanceMeters();
        double second = Geodesy.inverse(ROUTE.get(0), ROUTE.get(1)).distanceMeters();
        Drift.Step s = Drift.route(start, ROUTE, 0, first + second + 300);
        assertThat(s.next()).isEqualTo(2);
        assertThat(s.stopped()).isFalse();
        assertThat(length(start, ROUTE, 2, s.at())).isCloseTo(first + second + 300, within(0.01));
        assertThat(s.course()).isCloseTo(Geodesy.inverse(ROUTE.get(1), ROUTE.get(2)).initialBearing(), within(1e-6));
    }

    @Test
    void theRouteEndsOnItsLastPoint() {
        Drift.Step s = Drift.route(ROUTE.get(0), ROUTE, 1, 1_000_000);
        assertThat(s.at()).isEqualTo(ROUTE.get(2));
        assertThat(s.next()).isEqualTo(3);
        assertThat(s.stopped()).isTrue();
        assertThat(Drift.route(s.at(), ROUTE, s.next(), 500).at()).isEqualTo(ROUTE.get(2));
    }
}
