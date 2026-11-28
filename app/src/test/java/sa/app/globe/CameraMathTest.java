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
            s = CameraMath.orbit(new Camera(s, W, H), step[0], step[1]);
            GeoPoint now = centre(s);
            assertThat(apart(now, target)).as("centre moved at %s", s).isLessThan(Math.max(1, dist * 1e-6));
            assertThat(distance(s, now) / dist).as("distance changed at %s", s).isCloseTo(1, org.assertj.core.data.Offset.offset(1e-6));
        }
    }
}
