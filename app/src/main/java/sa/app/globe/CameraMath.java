package sa.app.globe;

import java.util.Optional;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.CameraState;

/**
 * The camera moves behind CameraController as plain geometry, so they can be tested without a GPU.
 */
final class CameraMath {

    private CameraMath() {
    }

    /** Right drag: turns and tilts around the ground point at the centre of the view. */
    static CameraState orbit(Camera cam, double dHeading, double dPitch) {
        CameraState s = cam.state();
        double newPitch = Math.max(-90, Math.min(-5, s.pitch() + dPitch));
        double newHeading = s.heading() + dHeading;
        Optional<GeoPoint> target = cam.pickEllipsoid(cam.width() / 2.0, cam.height() / 2.0);
        if (target.isEmpty()) {
            return s.withOrientation(newHeading, newPitch);
        }
        double[] t = Ecef.fromGeodetic(target.get().latitude(), target.get().longitude(), 0);
        double[] e = cam.eye();
        double dist = Math.sqrt(sq(e[0] - t[0]) + sq(e[1] - t[1]) + sq(e[2] - t[2]));
        double lat = Math.toRadians(target.get().latitude());
        double lon = Math.toRadians(target.get().longitude());
        double[] east = {-Math.sin(lon), Math.cos(lon), 0};
        double[] north = {-Math.sin(lat) * Math.cos(lon), -Math.sin(lat) * Math.sin(lon), Math.cos(lat)};
        double[] up = {Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)};
        double h = Math.toRadians(newHeading);
        double p = Math.toRadians(newPitch);
        double[] dir = new double[3];
        for (int i = 0; i < 3; i++) {
            dir[i] = Math.cos(p) * (Math.sin(h) * east[i] + Math.cos(h) * north[i]) + Math.sin(p) * up[i];
        }
        GeoPoint eye = Ecef.toGeodetic(t[0] - dir[0] * dist, t[1] - dir[1] * dist, t[2] - dir[2] * dist);
        return new CameraState(eye.latitude(), eye.longitude(), Math.max(CameraState.MIN_HEIGHT, eye.heightHae()),
            newHeading, newPitch, s.fovY());
    }

    private static double sq(double v) {
        return v * v;
    }
}
