package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Tests range fan settings, their saved form and the lines they draw. */
class RangeFansTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("ANDROID-me", "VIPER", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "test");
    private static final GeoPoint CENTER = GeoPoint.of(46.85, -121.76);

    @Test
    void ringsRunFromTheMinimumToTheMaximum() {
        assertThat(RangeFans.Fan.defaults().ranges()).containsExactly(100.0, 200.0, 300.0, 400.0, 500.0);
        assertThat(new RangeFans.Fan(0, 90, 0, 1000, 300, true, false, true).ranges())
            .containsExactly(300.0, 600.0, 900.0, 1000.0);
    }

    @Test
    void everyArcPointIsAtItsRingDistanceAndInsideTheSpread() {
        RangeFans.Fan f = new RangeFans.Fan(350, 60, 200, 1000, 200, true, true, true);
        List<List<GeoPoint>> arcs = RangeFans.arcs(CENTER, f);
        assertThat(arcs).hasSize(f.ranges().size());
        for (int i = 0; i < arcs.size(); i++) {
            double r = f.ranges().get(i);
            for (GeoPoint p : arcs.get(i)) {
                Geodesy.Inverse inv = Geodesy.inverse(CENTER, p);
                assertThat(inv.distanceMeters()).isCloseTo(r, within(0.01));
                double off = Math.abs(((inv.initialBearing() - 350 + 540) % 360) - 180);
                assertThat(off).isLessThanOrEqualTo(30.0001);
            }
            double first = Geodesy.inverse(CENTER, arcs.get(i).get(0)).initialBearing();
            double last = Geodesy.inverse(CENTER, arcs.get(i).get(arcs.get(i).size() - 1)).initialBearing();
            assertThat(first).isCloseTo(320, within(1e-6));
            assertThat(last).isCloseTo(20, within(1e-6));
        }
    }

    @Test
    void edgesAndOrientationLineFollowTheSettings() {
        RangeFans.Fan f = new RangeFans.Fan(90, 40, 100, 800, 100, true, true, true);
        List<List<GeoPoint>> edges = RangeFans.edges(CENTER, f);
        assertThat(edges).hasSize(2);
        assertThat(Geodesy.inverse(CENTER, edges.get(0).get(0)).distanceMeters()).isCloseTo(100, within(0.01));
        assertThat(Geodesy.inverse(CENTER, edges.get(0).get(1)).distanceMeters()).isCloseTo(800, within(0.01));
        assertThat(Geodesy.inverse(CENTER, edges.get(0).get(1)).initialBearing()).isCloseTo(70, within(1e-6));
        assertThat(Geodesy.inverse(CENTER, edges.get(1).get(1)).initialBearing()).isCloseTo(110, within(1e-6));
        List<GeoPoint> line = RangeFans.orientationLine(CENTER, f);
        assertThat(Geodesy.inverse(CENTER, line.get(1)).initialBearing()).isCloseTo(90, within(1e-6));
        assertThat(RangeFans.edges(CENTER, RangeFans.Fan.defaults())).isEmpty();
        assertThat(RangeFans.orientationLine(CENTER, RangeFans.Fan.defaults())).isEmpty();
    }

    @Test
    void aFanSurvivesBeingSavedAndRead() {
        RangeFans.Fan f = new RangeFans.Fan(12.5, 75, 50, 2500, 250, false, true, false);
        CotEvent e = RangeFans.event("fan-1", "Range Fan 1", CENTER, f, 0xFFFFFFFF, ME, Instant.parse("2026-11-28T12:00:00Z"));
        CotEvent back = CotXml.parse(CotXml.write(e));
        assertThat(RangeFans.read(back)).contains(f);
        assertThat(back.callsign()).contains("Range Fan 1");
        assertThat(TakGraphics.shape(back)).hasValueSatisfying(s -> {
            assertThat(s.kind()).isEqualTo(TakGraphics.ShapeKind.RANGE_FAN);
            assertThat(s.lines()).hasSize(f.ranges().size() + 1);
        });
    }

    @Test
    void impossibleSettingsAreRefused() {
        assertThatThrownBy(() -> new RangeFans.Fan(0, 0, 100, 500, 100, true, false, true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RangeFans.Fan(0, 90, 500, 500, 100, true, false, true))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RangeFans.Fan(0, 90, 0, 100_000, 1, true, false, true))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void viewSizedFanHasFiveEvenRingsOutToAnEighthOfTheEye() {
        for (double eye : new double[] {800, 4_000, 63_781, 250_000, 12_800_000}) {
            RangeFans.Fan f = RangeFans.Fan.forView(eye);
            java.util.List<Double> rings = f.ranges();
            assertThat(rings).hasSize(5);
            assertThat(f.maxMeters()).isBetween(eye / 8, eye / 8 * 1.1);
            for (int i = 0; i < rings.size(); i++) {
                assertThat(rings.get(i)).isCloseTo(f.maxMeters() * (i + 1) / 5, org.assertj.core.data.Offset.offset(1e-6));
            }
        }
        assertThat(RangeFans.Fan.forView(Double.NaN)).isEqualTo(RangeFans.Fan.defaults());
    }
}
