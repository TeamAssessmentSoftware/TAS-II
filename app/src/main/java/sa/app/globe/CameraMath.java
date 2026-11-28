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
    // how close to a pole a pan can take the eye; north-up panning has no way over the top
    private static final double POLE_STOP = 89.5;

    private CameraMath() {
    }

    /** Where a view is pointed: the ground point at its centre, the eye's distance to it, heading and pitch there. */
    record Pivot(GeoPoint target, double distance, double heading, double pitch) {
    }

    /** The view's pivot, or empty when its centre is past the horizon. */
    static Optional<Pivot> pivot(Camera cam) {
        Optional<GeoPoint> centre = cam.pickEllipsoid(cam.width() / 2.0, cam.height() / 2.0);
        if (centre.isEmpty()) {
            return Optional.empty();
        }
        GeoPoint c = centre.get();
        double[] t = Ecef.fromGeodetic(c.latitude(), c.longitude(), 0);
        double[] eye = cam.eye();
        double[][] f = frame(c.latitude(), c.longitude());
        // heading and pitch of the current view, measured where it meets the ground
        double[] view = unit(sub(t, eye));
        double pitch = Math.toDegrees(Math.asin(clamp(dot(view, f[2]))));
        double[] ahead = flat(view, vectors(cam.state())[2], f[2]);
        double heading = Math.toDegrees(Math.atan2(dot(ahead, f[0]), dot(ahead, f[1])));
        return Optional.of(new Pivot(c, norm(sub(t, eye)), heading, pitch));
    }

    /** The camera looking at the pivot's target from its distance, at this heading and pitch measured there. */
    static CameraState around(Pivot p, double heading, double pitch, double fovY) {
        GeoPoint c = p.target();
        double[] t = Ecef.fromGeodetic(c.latitude(), c.longitude(), 0);
        double[][] f = frame(c.latitude(), c.longitude());
        double h = Math.toRadians(heading);
        double pr = Math.toRadians(clampPitch(pitch));
        double[] across = add(scale(f[0], Math.sin(h)), scale(f[1], Math.cos(h)));
        double[] dir = add(scale(across, Math.cos(pr)), scale(f[2], Math.sin(pr)));
        double[] up = add(scale(across, -Math.sin(pr)), scale(f[2], Math.cos(pr)));
        return fromVectors(sub(t, scale(dir, p.distance())), dir, up, fovY);
    }

    /**
     * Right drag, Shift+arrows and the tilt slider: turns by {@code dHeading} and tilts by {@code dPitch} around
     * the ground point at the centre of the view, keeping that point and the distance to it. With
     * {@code toPitch} set, tilts to that pitch instead. Looking past the horizon, it turns in place.
     */
    static CameraState orbit(Camera cam, double dHeading, double dPitch, Double toPitch) {
        CameraState s = cam.state();
        Optional<Pivot> pivot = pivot(cam);
        if (pivot.isEmpty()) {
            double pitch = toPitch != null ? toPitch : s.pitch() + dPitch;
            return s.withOrientation(s.heading() + dHeading, clampPitch(pitch));
        }
        Pivot p = pivot.get();
        return around(p, p.heading() + dHeading, toPitch != null ? toPitch : p.pitch() + dPitch, s.fovY());
    }

    /**
     * Left drag and the arrow keys: turns the globe so the ground under {@code from} comes under {@code to},
     * keeping height, tilt and heading, so north stays put. Empty when either point is off the globe.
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
        return Optional.of(rotated(s, unit(axis), angle));
    }

    /**
     * Mouse wheel and zoom buttons: changes height by {@code factor} (below 1 zooms in) and keeps the ground under
     * the pointer under it, with heading and tilt as they were. Past the horizon it only changes height.
     */
    static CameraState zoom(Camera cam, double factor, double atX, double atY, double minHeight, double maxHeight) {
        CameraState s = cam.state();
        double h = Math.max(minHeight, Math.min(maxHeight, s.height() * factor));
        Optional<GeoPoint> anchor = cam.pickEllipsoid(atX, atY);
        if (anchor.isEmpty()) {
            return s.withHeight(h);
        }
        // first guess: the eye slid along the line to the anchor; then pans put the anchor back under the pointer
        double[] g = Ecef.fromGeodetic(anchor.get().latitude(), anchor.get().longitude(), 0);
        double[] slid = add(g, scale(sub(vectors(s)[0], g), h / s.height()));
        GeoPoint e = Ecef.toGeodetic(slid[0], slid[1], slid[2]);
        CameraState z = new CameraState(e.latitude(), e.longitude(), h, s.heading(), s.pitch(), s.fovY());
        for (int i = 0; i < 3; i++) {
            Camera c = new Camera(z, cam.width(), cam.height());
            var at = c.project(anchor.get());
            if (at.isEmpty() || Math.hypot(at.get().x - atX, at.get().y - atY) < 0.05) {
                break;
            }
            z = pan(c, at.get().x, at.get().y, atX, atY).orElse(z);
        }
        return z;
    }

    // the eye carried by a rotation of the globe at the same height and tilt; north stays where it was, since
    // only a right drag turns the view, and the eye stops short of a pole rather than flipping over it
    private static CameraState rotated(CameraState s, double[] axis, double angle) {
        double[] eye = rotate(Ecef.fromGeodetic(s.latitude(), s.longitude(), s.height()), axis, angle);
        GeoPoint g = Ecef.toGeodetic(eye[0], eye[1], eye[2]);
        double lat = g.latitude();
        double lon = g.longitude();
        if (Math.abs(lat) > POLE_STOP) {
            // over the top the longitude swings half way round; keep the old one there
            boolean crossed = Math.abs(GeoPoint.normalizeLongitude(lon - s.longitude())) > 90;
            lat = Math.copySign(POLE_STOP, lat);
            lon = crossed ? s.longitude() : lon;
        }
        return new CameraState(lat, lon, s.height(), s.heading(), s.pitch(), s.fovY());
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
