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

/** Tests that camera moves keep the center of the view and the eye's distance. */
class CameraMathTest {

    private static final int W = 1200;
    private static final int H = 800;

    // Starting views for the drag tests.
    static List<CameraState> starts() {
        return List.of(
            CameraState.lookingDown(38.9, -77.03, 30_000),
            CameraState.lookingDown(38.9, -77.03, 2_000_000),
            new CameraState(38.9, -77.03, 5_000, 30, -35, 50),
            CameraState.lookingDown(85, 20, 400_000),
            new CameraState(-33.9, 151.2, 50_000, 300, -60, 50),
            CameraState.lookingDown(0.5, 179.9, 100_000));
    }

    private static GeoPoint center(CameraState s) {
        return new Camera(s, W, H).pickEllipsoid(W / 2.0, H / 2.0).orElseThrow();
    }

    private static double distance(CameraState s, GeoPoint g) {
        double[] e = new Camera(s, W, H).eye();
        double[] t = Ecef.fromGeodetic(g.latitude(), g.longitude(), 0);
        return Math.sqrt(Math.pow(e[0] - t[0], 2) + Math.pow(e[1] - t[1], 2) + Math.pow(e[2] - t[2], 2));
    }

    // Short-range distance in meters.
    private static double apart(GeoPoint a, GeoPoint b) {
        double[] p = Ecef.fromGeodetic(a.latitude(), a.longitude(), 0);
        double[] q = Ecef.fromGeodetic(b.latitude(), b.longitude(), 0);
        return Math.sqrt(Math.pow(p[0] - q[0], 2) + Math.pow(p[1] - q[1], 2) + Math.pow(p[2] - q[2], 2));
    }

    @ParameterizedTest
    @MethodSource("starts")
    void rightDragTurnsAndTiltsAroundTheCenterOnly(CameraState start) {
        GeoPoint target = center(start);
        double dist = distance(start, target);
        // Long right drag that tilts up while turning, then back down.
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
            GeoPoint now = center(s);
            assertThat(apart(now, target)).as("center moved at %s", s).isLessThan(Math.max(1, dist * 1e-6));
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
        // Panning never turns the view.
        assertThat(moved.heading()).isEqualTo(start.heading());
        var at = new Camera(moved, W, H).project(grabbed).orElseThrow();
        // Ground follows the pointer within a few pixels.
        assertThat(Math.hypot(at.x - tx, at.y - ty)).isLessThan(3.0);
        // Dragging back returns the camera.
        CameraState back = CameraMath.pan(new Camera(moved, W, H), tx, ty, fx, fy).orElseThrow();
        // Round trip lands within two pixels of ground.
        assertThat(apart(center(back), center(start))).isLessThan(2 * new Camera(start, W, H).groundResolution());
    }

    @org.junit.jupiter.api.Test
    void leftDragTowardAPoleStopsShortWithNorthStillUp() {
        // Repeated drags toward the pole stop at the pole.
        CameraState s = CameraState.lookingDown(88, 20, 300_000);
        for (int i = 0; i < 60; i++) {
            s = CameraMath.pan(new Camera(s, W, H), W / 2.0, H / 2.0 - 20, W / 2.0, H / 2.0 + 20).orElseThrow();
            assertThat(s.heading()).isEqualTo(0);
            assertThat(Math.abs(GeoPoint.normalizeLongitude(s.longitude() - 20))).isLessThan(90);
            assertThat(s.height()).isCloseTo(300_000, org.assertj.core.data.Offset.offset(1e-3));
        }
        assertThat(s.latitude()).isGreaterThan(89.4);
        // Dragging back moves away from the pole.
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
    void tiltSliderTiltsAroundTheCenter(CameraState start) {
        GeoPoint target = center(start);
        CameraState s = start;
        for (double pitch : new double[] {-60, -20, -5, -45, -90}) {
            s = CameraMath.orbit(new Camera(s, W, H), 0, 0, pitch);
            assertThat(apart(center(s), target)).isLessThan(Math.max(1, distance(start, target) * 1e-6));
            // View meets the ground at the slider's angle.
            double[] e = new Camera(s, W, H).eye();
            double[] t = Ecef.fromGeodetic(target.latitude(), target.longitude(), 0);
            double[] v = {t[0] - e[0], t[1] - e[1], t[2] - e[2]};
            double n = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
            double lat = Math.toRadians(target.latitude());
            double lon = Math.toRadians(target.longitude());
            double up = (v[0] * Math.cos(lat) * Math.cos(lon) + v[1] * Math.cos(lat) * Math.sin(lon) + v[2] * Math.sin(lat)) / n;
            // Clamp rounding past -1.
            assertThat(Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, up))))).isCloseTo(pitch, org.assertj.core.data.Offset.offset(1e-6));
        }
    }

    @ParameterizedTest
    @MethodSource("starts")
    void resettingHeadingAndTiltKeepsTheCenter(CameraState start) {
        GeoPoint target = center(start);
        CameraMath.Pivot p = CameraMath.pivot(new Camera(start, W, H)).orElseThrow();
        CameraState reset = CameraMath.around(p, 0, -90, start.fovY());
        assertThat(apart(center(reset), target)).isLessThan(Math.max(1, p.distance() * 1e-6));
        assertThat(reset.pitch()).isCloseTo(-90, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(Math.abs(GeoPoint.normalizeLongitude(reset.heading()))).isLessThan(1e-6);
        assertThat(distance(reset, target)).isCloseTo(p.distance(), org.assertj.core.data.Offset.offset(p.distance() * 1e-6));
    }

    // Views above a plateau 1,500 m above the ellipsoid.
    static List<CameraState> plateauViews() {
        return List.of(
            CameraState.lookingDown(46.85, -121.76, 6_000),
            new CameraState(46.85, -121.76, 2_500, 40, -20, 50),
            new CameraState(46.85, -121.76, 4_000, 200, -45, 50));
    }

    private static final CameraController.Ground PLATEAU = (lat, lon) -> 1_500;

    @ParameterizedTest
    @MethodSource("plateauViews")
    void zoomOverTerrainKeepsTheGroundUnderThePointerAndStaysAboveIt(CameraState start) {
        CameraState s = start;
        double px = W * 0.7;
        double py = H * 0.6;
        for (int i = 0; i < 40; i++) {
            Camera cam = new Camera(s, W, H, 1_500);
            GeoPoint under = CameraMath.pickGround(cam, px, py, PLATEAU).orElseThrow();
            assertThat(under.heightHae()).isEqualTo(1_500);
            s = CameraMath.zoom(cam, 0.8, px, py, 10, 30_000_000, PLATEAU);
            var at = new Camera(s, W, H, 1_500).project(under).orElseThrow();
            assertThat(Math.hypot(at.x - px, at.y - py)).isLessThan(1.0);
            assertThat(s.height()).isGreaterThan(1_500);
        }
    }

    @ParameterizedTest
    @MethodSource("plateauViews")
    void panOverTerrainMovesTheGrabbedGroundToThePointer(CameraState start) {
        Camera cam = new Camera(start, W, H, 1_500);
        GeoPoint grabbed = CameraMath.pickGround(cam, W * 0.4, H * 0.55, PLATEAU).orElseThrow();
        CameraState s = CameraMath.pan(cam, W * 0.4, H * 0.55, W * 0.6, H * 0.5, PLATEAU).orElseThrow();
        var at = new Camera(s, W, H, 1_500).project(grabbed).orElseThrow();
        assertThat(Math.hypot(at.x - W * 0.6, at.y - H * 0.5)).isLessThan(0.5);
    }
}
