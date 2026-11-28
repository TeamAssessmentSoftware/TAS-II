package sa.app.globe;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.CameraState;

/**
 * Right drag must turn and tilt around the point at the centre of the view and nothing else: that point stays
 * put and so does the eye's distance to it, wherever the camera starts, however long the drag.
 */
class CameraMathTest {

    private static final int W = 1200;
    private static final int H = 800;

    // where users start a right drag: low and high, straight down and tilted, near a pole, the antimeridian, south
    static List<CameraState> starts() {
        return List.of(
            CameraState.lookingDown(38.9, -77.03, 30_000),
            CameraState.lookingDown(38.9, -77.03, 2_000_000),
            new CameraState(38.9, -77.03, 5_000, 30, -35, 50),
            CameraState.lookingDown(85, 20, 400_000),
            new CameraState(-33.9, 151.2, 50_000, 300, -60, 50),
            CameraState.lookingDown(0.5, 179.9, 100_000));
    }

    private static GeoPoint centre(CameraState s) {
        return new Camera(s, W, H).pickEllipsoid(W / 2.0, H / 2.0).orElseThrow();
    }

    private static double distance(CameraState s, GeoPoint g) {
        double[] e = new Camera(s, W, H).eye();
        double[] t = Ecef.fromGeodetic(g.latitude(), g.longitude(), 0);
        return Math.sqrt(Math.pow(e[0] - t[0], 2) + Math.pow(e[1] - t[1], 2) + Math.pow(e[2] - t[2], 2));
    }

    // metres between two ground points, short range
    private static double apart(GeoPoint a, GeoPoint b) {
        double[] p = Ecef.fromGeodetic(a.latitude(), a.longitude(), 0);
        double[] q = Ecef.fromGeodetic(b.latitude(), b.longitude(), 0);
        return Math.sqrt(Math.pow(p[0] - q[0], 2) + Math.pow(p[1] - q[1], 2) + Math.pow(p[2] - q[2], 2));
    }

    @ParameterizedTest
    @MethodSource("starts")
    void rightDragTurnsAndTiltsAroundTheCentreOnly(CameraState start) {
        GeoPoint target = centre(start);
        double dist = distance(start, target);
        // a long right drag: tilt toward the horizon while turning, then back down, as a hand does it
        List<double[]> steps = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            steps.add(new double[] {1.5, 0.6});
        }
        for (int i = 0; i < 120; i++) {
            steps.add(new double[] {-0.8, -0.5});
        }
        CameraState s = start;
        for (double[] step : steps) {
            s = CameraMath.orbit(new Camera(s, W, H), step[0], step[1], null);
            GeoPoint now = centre(s);
            assertThat(apart(now, target)).as("centre moved at %s", s).isLessThan(Math.max(1, dist * 1e-6));
            assertThat(distance(s, now) / dist).as("distance changed at %s", s).isCloseTo(1, org.assertj.core.data.Offset.offset(1e-6));
        }
    }

    @ParameterizedTest
    @MethodSource("starts")
    void leftDragKeepsTheGroundUnderThePointerAndTheHeight(CameraState start) {
        Camera cam = new Camera(start, W, H);
        double fx = W / 2.0 + 40;
        double fy = H / 2.0 + 30;
        double tx = fx - 25;
        double ty = fy + 35;
        GeoPoint grabbed = cam.pickEllipsoid(fx, fy).orElseThrow();
        CameraState moved = CameraMath.pan(cam, fx, fy, tx, ty).orElseThrow();
        assertThat(moved.height()).isCloseTo(start.height(), org.assertj.core.data.Offset.offset(1e-6));
        // north stays where it was: panning never turns the view
        assertThat(moved.heading()).isEqualTo(start.heading());
        var at = new Camera(moved, W, H).project(grabbed).orElseThrow();
        // the ground follows the pointer; holding north lets it slip a little where meridians converge
        assertThat(Math.hypot(at.x - tx, at.y - ty)).isLessThan(3.0);
        // and dragging back puts the camera where it was
        CameraState back = CameraMath.pan(new Camera(moved, W, H), tx, ty, fx, fy).orElseThrow();
        // within two pixels' worth of ground: with north held a round trip is not exact, but it is not visible
        assertThat(apart(centre(back), centre(start))).isLessThan(2 * new Camera(start, W, H).groundResolution());
    }

    @org.junit.jupiter.api.Test
    void leftDragTowardAPoleStopsShortWithNorthStillUp() {
        // dragging the globe down from 88 north again and again: the view reaches the pole and stays there
        CameraState s = CameraState.lookingDown(88, 20, 300_000);
        for (int i = 0; i < 60; i++) {
            s = CameraMath.pan(new Camera(s, W, H), W / 2.0, H / 2.0 - 20, W / 2.0, H / 2.0 + 20).orElseThrow();
            assertThat(s.heading()).isEqualTo(0);
            assertThat(Math.abs(GeoPoint.normalizeLongitude(s.longitude() - 20))).isLessThan(90);
            assertThat(s.height()).isCloseTo(300_000, org.assertj.core.data.Offset.offset(1e-3));
        }
        assertThat(s.latitude()).isGreaterThan(89.4);
        // and dragging back brings it away again
        for (int i = 0; i < 20; i++) {
            s = CameraMath.pan(new Camera(s, W, H), W / 2.0, H / 2.0 + 20, W / 2.0, H / 2.0 - 20).orElseThrow();
        }
        assertThat(s.latitude()).isLessThan(88);
    }

    @ParameterizedTest
    @MethodSource("starts")
    void zoomKeepsTheGroundUnderThePointer(CameraState start) {
        Camera cam = new Camera(start, W, H);
        double px = W / 2.0 + 120;
        double py = H / 2.0 + 90;
        GeoPoint under = cam.pickEllipsoid(px, py).orElseThrow();
        for (double factor : new double[] {0.5, 1.6}) {
            CameraState z = CameraMath.zoom(cam, factor, px, py, 10, 30_000_000);
            var at = new Camera(z, W, H).project(under).orElseThrow();
            assertThat(Math.hypot(at.x - px, at.y - py)).as("factor %s", factor).isLessThan(1.0);
            assertThat(z.height() / start.height()).isCloseTo(factor, org.assertj.core.data.Offset.offset(0.02 * factor));
        }
    }

    @ParameterizedTest
    @MethodSource("starts")
    void tiltSliderTiltsAroundTheCentre(CameraState start) {
        GeoPoint target = centre(start);
        CameraState s = start;
        for (double pitch : new double[] {-60, -20, -5, -45, -90}) {
            s = CameraMath.orbit(new Camera(s, W, H), 0, 0, pitch);
            assertThat(apart(centre(s), target)).isLessThan(Math.max(1, distance(start, target) * 1e-6));
            // the view meets the ground at the slider's angle
            double[] e = new Camera(s, W, H).eye();
            double[] t = Ecef.fromGeodetic(target.latitude(), target.longitude(), 0);
            double[] v = {t[0] - e[0], t[1] - e[1], t[2] - e[2]};
            double n = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
            double lat = Math.toRadians(target.latitude());
            double lon = Math.toRadians(target.longitude());
            double up = (v[0] * Math.cos(lat) * Math.cos(lon) + v[1] * Math.cos(lat) * Math.sin(lon) + v[2] * Math.sin(lat)) / n;
            // rounding can put straight down a hair past -1
            assertThat(Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, up))))).isCloseTo(pitch, org.assertj.core.data.Offset.offset(1e-6));
        }
    }

    @ParameterizedTest
    @MethodSource("starts")
    void resettingHeadingAndTiltKeepsTheCentre(CameraState start) {
        GeoPoint target = centre(start);
        CameraMath.Pivot p = CameraMath.pivot(new Camera(start, W, H)).orElseThrow();
        CameraState reset = CameraMath.around(p, 0, -90, start.fovY());
        assertThat(apart(centre(reset), target)).isLessThan(Math.max(1, p.distance() * 1e-6));
        assertThat(reset.pitch()).isCloseTo(-90, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(Math.abs(GeoPoint.normalizeLongitude(reset.heading()))).isLessThan(1e-6);
        assertThat(distance(reset, target)).isCloseTo(p.distance(), org.assertj.core.data.Offset.offset(p.distance() * 1e-6));
    }
}
