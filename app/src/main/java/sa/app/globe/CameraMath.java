package sa.app.globe;

import java.util.Optional;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.CameraState;

/**
 * The camera moves behind CameraController as plain geometry, so they can be tested without a GPU. Each move
 * works on the camera's real eye, view and up vectors and turns them back into heading and pitch in the eye's
 * own frame. Heading and pitch mean something different at every point of the globe, so mixing one place's
 * frame with another's leaves the camera looking a little off; repeated on every mouse event that drift ran
 * away, pulling the view up into space and over to the poles during a right drag.
 */
final class CameraMath {

    /** The most the view tilts from straight down, as in TAKX, so its centre stays on the ground. */
    static final double MAX_TILT = 85;

    private CameraMath() {
    }

    /**
     * Right drag, Shift+arrows and the tilt slider: turns by {@code dHeading} and tilts by {@code dPitch} around
     * the ground point at the centre of the view, keeping that point and the distance to it. With
     * {@code toPitch} set, tilts to that pitch instead. Looking past the horizon, it turns in place.
     */
    static CameraState orbit(Camera cam, double dHeading, double dPitch, Double toPitch) {
        CameraState s = cam.state();
        Optional<GeoPoint> centre = cam.pickEllipsoid(cam.width() / 2.0, cam.height() / 2.0);
        if (centre.isEmpty()) {
            double pitch = toPitch != null ? toPitch : s.pitch() + dPitch;
            return s.withOrientation(s.heading() + dHeading, clampPitch(pitch));
        }
        GeoPoint c = centre.get();
        double[] t = Ecef.fromGeodetic(c.latitude(), c.longitude(), 0);
        double[] eye = cam.eye();
        double dist = norm(sub(t, eye));
        double[][] f = frame(c.latitude(), c.longitude());
        // heading and pitch of the current view, measured where it meets the ground
        double[] view = unit(sub(t, eye));
        double pitch = Math.toDegrees(Math.asin(clamp(dot(view, f[2]))));
        double[] ahead = flat(view, vectors(s)[2], f[2]);
        double heading = Math.toDegrees(Math.atan2(dot(ahead, f[0]), dot(ahead, f[1])));
        double h = Math.toRadians(heading + dHeading);
        double p = Math.toRadians(clampPitch(toPitch != null ? toPitch : pitch + dPitch));
        double[] across = add(scale(f[0], Math.sin(h)), scale(f[1], Math.cos(h)));
        double[] dir = add(scale(across, Math.cos(p)), scale(f[2], Math.sin(p)));
        double[] up = add(scale(across, -Math.sin(p)), scale(f[2], Math.cos(p)));
        return fromVectors(sub(t, scale(dir, dist)), dir, up, s.fovY());
    }

    /**
     * Left drag and the arrow keys: turns the globe so the ground under {@code from} comes under {@code to},
     * keeping height and tilt. A rotation rather than a shift in latitude and longitude, so it carries on over
     * the poles instead of sticking there. Empty when either point is off the globe.
     */
    static Optional<CameraState> pan(Camera cam, double fromX, double fromY, double toX, double toY) {
        Optional<GeoPoint> a = cam.pickEllipsoid(fromX, fromY);
        Optional<GeoPoint> b = cam.pickEllipsoid(toX, toY);
        if (a.isEmpty() || b.isEmpty()) {
            return Optional.empty();
        }
        double[] pa = unit(Ecef.fromGeodetic(a.get().latitude(), a.get().longitude(), 0));
        double[] pb = unit(Ecef.fromGeodetic(b.get().latitude(), b.get().longitude(), 0));
        // the rotation taking what is under the pointer now to what was under it at the last event
        double[] axis = cross(pb, pa);
        double angle = Math.atan2(norm(axis), dot(pb, pa));
        CameraState s = cam.state();
        if (angle < 1e-12) {
            return Optional.of(s);
        }
        axis = unit(axis);
        double[][] v = vectors(s);
        double[] eye = rotate(v[0], axis, angle);
        // a sphere's rotation, on an ellipsoid: keep the height above ground so panning north does not climb
        GeoPoint g = Ecef.toGeodetic(eye[0], eye[1], eye[2]);
        eye = Ecef.fromGeodetic(g.latitude(), g.longitude(), s.height());
        return Optional.of(fromVectors(eye, rotate(v[1], axis, angle), rotate(v[2], axis, angle), s.fovY()));
    }

    /**
     * Mouse wheel and zoom buttons: moves the eye along the ray through the pointer, so the ground under it stays
     * under it, by {@code factor} of the height (below 1 zooms in). Past the horizon it only changes height.
     */
    static CameraState zoom(Camera cam, double factor, double atX, double atY, double minHeight, double maxHeight) {
        CameraState s = cam.state();
        double target = Math.max(minHeight, Math.min(maxHeight, s.height() * factor));
        Optional<GeoPoint> anchor = cam.pickEllipsoid(atX, atY);
        if (anchor.isEmpty()) {
            return s.withHeight(target);
        }
        double k = target / s.height();
        double[] g = Ecef.fromGeodetic(anchor.get().latitude(), anchor.get().longitude(), 0);
        double[][] v = vectors(s);
        double[] eye = add(g, scale(sub(v[0], g), k));
        return fromVectors(eye, v[1], v[2], s.fovY());
    }

    /** The camera state for an eye at {@code eye} looking along {@code dir}, with {@code up} toward the top of the view. */
    static CameraState fromVectors(double[] eye, double[] dir, double[] up, double fovY) {
        GeoPoint g = Ecef.toGeodetic(eye[0], eye[1], eye[2]);
        double[][] f = frame(g.latitude(), g.longitude());
        double pitch = Math.toDegrees(Math.asin(clamp(dot(unit(dir), f[2]))));
        double[] ahead = flat(unit(dir), up, f[2]);
        double heading = Math.toDegrees(Math.atan2(dot(ahead, f[0]), dot(ahead, f[1])));
        return new CameraState(g.latitude(), g.longitude(), g.heightHae(), heading, pitch, fovY);
    }

    // the eye, view direction and up vector a camera state stands for, as Camera builds them
    static double[][] vectors(CameraState s) {
        double[][] f = frame(s.latitude(), s.longitude());
        double h = Math.toRadians(s.heading());
        double p = Math.toRadians(s.pitch());
        double[] across = add(scale(f[0], Math.sin(h)), scale(f[1], Math.cos(h)));
        return new double[][] {Ecef.fromGeodetic(s.latitude(), s.longitude(), s.height()),
            add(scale(across, Math.cos(p)), scale(f[2], Math.sin(p))),
            add(scale(across, -Math.sin(p)), scale(f[2], Math.cos(p)))};
    }

    // which way along the ground the view faces: the view's own direction, or the top of the view when it
    // looks straight down and the direction says nothing about heading
    private static double[] flat(double[] dir, double[] up, double[] vertical) {
        double[] a = sub(dir, scale(vertical, dot(dir, vertical)));
        if (norm(a) < 1e-9) {
            a = sub(up, scale(vertical, dot(up, vertical)));
        }
        return unit(a);
    }

    // east, north and up at a point, along the ellipsoid normal as Camera uses them
    private static double[][] frame(double latDeg, double lonDeg) {
        double lat = Math.toRadians(latDeg);
        double lon = Math.toRadians(lonDeg);
        return new double[][] {{-Math.sin(lon), Math.cos(lon), 0},
            {-Math.sin(lat) * Math.cos(lon), -Math.sin(lat) * Math.sin(lon), Math.cos(lat)},
            {Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)}};
    }

    private static double clampPitch(double p) {
        return Math.max(-90, Math.min(MAX_TILT - 90, p));
    }

    // Rodrigues' rotation of v about a unit axis
    private static double[] rotate(double[] v, double[] k, double angle) {
        double c = Math.cos(angle);
        double sn = Math.sin(angle);
        return add(add(scale(v, c), scale(cross(k, v), sn)), scale(k, dot(k, v) * (1 - c)));
    }

    private static double clamp(double v) {
        return Math.max(-1, Math.min(1, v));
    }

    private static double[] add(double[] a, double[] b) {
        return new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]};
    }

    private static double[] sub(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double[] scale(double[] a, double k) {
        return new double[] {a[0] * k, a[1] * k, a[2] * k};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double norm(double[] a) {
        return Math.sqrt(dot(a, a));
    }

    private static double[] unit(double[] a) {
        double n = norm(a);
        return n == 0 ? a : scale(a, 1 / n);
    }
}
