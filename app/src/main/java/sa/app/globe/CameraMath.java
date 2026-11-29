package sa.app.globe;

import java.util.Optional;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.CameraState;

/** Camera moves as plain geometry so they can be tested without a GPU. */
final class CameraMath {

    /** Maximum tilt from straight down, in degrees. */
    static final double MAX_TILT = 85;
    // Closest latitude to a pole that a pan can reach.
    private static final double POLE_STOP = 89.5;

    private CameraMath() {
    }

    /** Ground point at the centre of the view with the eye's distance, heading and pitch. */
    record Pivot(GeoPoint target, double distance, double heading, double pitch) {
    }

    /** Point under a pixel on the terrain where ground heights are known, else on the ellipsoid. */
    static Optional<GeoPoint> pickGround(Camera cam, double x, double y, CameraController.Ground ground) {
        Optional<GeoPoint> p = cam.pickEllipsoid(x, y);
        // Raises the pick to the ground height found under it until the height settles.
        for (int i = 0; ground != null && i < 4 && p.isPresent(); i++) {
            double g = ground.at(p.get().latitude(), p.get().longitude());
            if (Double.isNaN(g) || Math.abs(g - p.get().heightHae()) < 0.5) {
                break;
            }
            Optional<GeoPoint> q = cam.pickAtHeight(x, y, g);
            if (q.isEmpty()) {
                break;
            }
            p = q;
        }
        return p;
    }

    /** The view's pivot, or empty when its centre is past the horizon. */
    static Optional<Pivot> pivot(Camera cam) {
        return pivot(cam, null);
    }

    /** The view's pivot on the terrain, or empty when its centre is past the horizon. */
    static Optional<Pivot> pivot(Camera cam, CameraController.Ground ground) {
        Optional<GeoPoint> centre = pickGround(cam, cam.width() / 2.0, cam.height() / 2.0, ground);
        if (centre.isEmpty()) {
            return Optional.empty();
        }
        GeoPoint c = centre.get();
        double[] t = Ecef.fromGeodetic(c.latitude(), c.longitude(), c.heightHae());
        double[] eye = cam.eye();
        double[][] f = frame(c.latitude(), c.longitude());
        // Heading and pitch measured at the ground point.
        double[] view = unit(sub(t, eye));
        double pitch = Math.toDegrees(Math.asin(clamp(dot(view, f[2]))));
        double[] ahead = flat(view, vectors(cam.state())[2], f[2]);
        double heading = Math.toDegrees(Math.atan2(dot(ahead, f[0]), dot(ahead, f[1])));
        return Optional.of(new Pivot(c, norm(sub(t, eye)), heading, pitch));
    }

    /** Camera looking at the pivot from its distance at the given heading and pitch. */
    static CameraState around(Pivot p, double heading, double pitch, double fovY) {
        GeoPoint c = p.target();
        double[] t = Ecef.fromGeodetic(c.latitude(), c.longitude(), c.heightHae());
        double[][] f = frame(c.latitude(), c.longitude());
        double h = Math.toRadians(heading);
        double pr = Math.toRadians(clampPitch(pitch));
        double[] across = add(scale(f[0], Math.sin(h)), scale(f[1], Math.cos(h)));
        double[] dir = add(scale(across, Math.cos(pr)), scale(f[2], Math.sin(pr)));
        double[] up = add(scale(across, -Math.sin(pr)), scale(f[2], Math.cos(pr)));
        return fromVectors(sub(t, scale(dir, p.distance())), dir, up, fovY);
    }

    /** Turns and tilts around the centre of the view, or tilts to a set pitch. */
    static CameraState orbit(Camera cam, double dHeading, double dPitch, Double toPitch) {
        return orbit(cam, dHeading, dPitch, toPitch, null);
    }

    /** Turns and tilts around the terrain at the centre of the view, or tilts to a set pitch. */
    static CameraState orbit(Camera cam, double dHeading, double dPitch, Double toPitch,
            CameraController.Ground ground) {
        CameraState s = cam.state();
        Optional<Pivot> pivot = pivot(cam, ground);
        if (pivot.isEmpty()) {
            double pitch = toPitch != null ? toPitch : s.pitch() + dPitch;
            return s.withOrientation(s.heading() + dHeading, clampPitch(pitch));
        }
        Pivot p = pivot.get();
        return around(p, p.heading() + dHeading, toPitch != null ? toPitch : p.pitch() + dPitch, s.fovY());
    }

    /** Pans the globe so the ground under one point moves to another, keeping north up. */
    static Optional<CameraState> pan(Camera cam, double fromX, double fromY, double toX, double toY) {
        return pan(cam, fromX, fromY, toX, toY, null);
    }

    /** Pans the globe so the terrain under one point moves to another, keeping north up. */
    static Optional<CameraState> pan(Camera cam, double fromX, double fromY, double toX, double toY,
            CameraController.Ground ground) {
        Optional<GeoPoint> a = pickGround(cam, fromX, fromY, ground);
        return a.isEmpty() ? Optional.empty() : panAt(cam, a.get(), toX, toY);
    }

    // Rotates the globe so a ground point keeps its height and moves under a pixel.
    private static Optional<CameraState> panAt(Camera cam, GeoPoint a, double toX, double toY) {
        Optional<GeoPoint> b = cam.pickAtHeight(toX, toY, a.heightHae());
        if (b.isEmpty()) {
            return Optional.empty();
        }
        double[] pa = unit(Ecef.fromGeodetic(a.latitude(), a.longitude(), a.heightHae()));
        double[] pb = unit(Ecef.fromGeodetic(b.get().latitude(), b.get().longitude(), a.heightHae()));
        // Rotation from the last pointer position to the current one.
        double[] axis = cross(pb, pa);
        double angle = Math.atan2(norm(axis), dot(pb, pa));
        CameraState s = cam.state();
        if (angle < 1e-12) {
            return Optional.of(s);
        }
        return Optional.of(rotated(s, unit(axis), angle));
    }

    /** Zooms by a factor while keeping the ground under the pointer in place. */
    static CameraState zoom(Camera cam, double factor, double atX, double atY, double minHeight, double maxHeight) {
        return zoom(cam, factor, atX, atY, minHeight, maxHeight, null);
    }

    /** Zooms toward the terrain under the pointer, never closer to it than the minimum height. */
    static CameraState zoom(Camera cam, double factor, double atX, double atY, double minHeight, double maxHeight,
            CameraController.Ground ground) {
        CameraState s = cam.state();
        Optional<GeoPoint> anchor = pickGround(cam, atX, atY, ground);
        if (anchor.isEmpty()) {
            return s.withHeight(Math.max(minHeight, Math.min(maxHeight, s.height() * factor)));
        }
        GeoPoint a = anchor.get();
        double[] g = Ecef.fromGeodetic(a.latitude(), a.longitude(), a.heightHae());
        double[] eye = vectors(s)[0];
        double dist = norm(sub(eye, g));
        double above = s.height() - a.heightHae();
        // Scales the eye's offset from the anchor, keeping both its distance and its height above the anchor.
        double ratio = factor;
        if (above > 0 && above * ratio < minHeight) {
            ratio = minHeight / above;
        }
        if (dist * ratio < minHeight) {
            ratio = minHeight / dist;
        }
        if (factor < 1) {
            ratio = Math.min(1, ratio);
        }
        if (above > 0 && a.heightHae() + above * ratio > maxHeight) {
            ratio = (maxHeight - a.heightHae()) / above;
        }
        double h = a.heightHae() + above * ratio;
        double[] slid = add(g, scale(sub(eye, g), ratio));
        GeoPoint e = Ecef.toGeodetic(slid[0], slid[1], slid[2]);
        CameraState z = new CameraState(e.latitude(), e.longitude(), h, s.heading(), s.pitch(), s.fovY());
        // Pans the anchor back under the pointer.
        for (int i = 0; i < 3; i++) {
            Camera c = new Camera(z, cam.width(), cam.height(), cam.groundHeight());
            var at = c.project(a);
            if (at.isEmpty() || Math.hypot(at.get().x - atX, at.get().y - atY) < 0.05) {
                break;
            }
            z = panAt(c, a, atX, atY).orElse(z);
        }
        return z;
    }

    // Moves the eye with a rotation of the globe, stopping short of the poles.
    private static CameraState rotated(CameraState s, double[] axis, double angle) {
        double[] eye = rotate(Ecef.fromGeodetic(s.latitude(), s.longitude(), s.height()), axis, angle);
        GeoPoint g = Ecef.toGeodetic(eye[0], eye[1], eye[2]);
        double lat = g.latitude();
        double lon = g.longitude();
        if (Math.abs(lat) > POLE_STOP) {
            // Keep the old longitude when a pole crossing flips it.
            boolean crossed = Math.abs(GeoPoint.normalizeLongitude(lon - s.longitude())) > 90;
            lat = Math.copySign(POLE_STOP, lat);
            lon = crossed ? s.longitude() : lon;
        }
        return new CameraState(lat, lon, s.height(), s.heading(), s.pitch(), s.fovY());
    }

    /** Builds a camera state from eye, direction and up vectors. */
    static CameraState fromVectors(double[] eye, double[] dir, double[] up, double fovY) {
        GeoPoint g = Ecef.toGeodetic(eye[0], eye[1], eye[2]);
        double[][] f = frame(g.latitude(), g.longitude());
        double pitch = Math.toDegrees(Math.asin(clamp(dot(unit(dir), f[2]))));
        double[] ahead = flat(unit(dir), up, f[2]);
        double heading = Math.toDegrees(Math.atan2(dot(ahead, f[0]), dot(ahead, f[1])));
        return new CameraState(g.latitude(), g.longitude(), g.heightHae(), heading, pitch, fovY);
    }

    // Eye, direction and up vectors for a camera state.
    static double[][] vectors(CameraState s) {
        double[][] f = frame(s.latitude(), s.longitude());
        double h = Math.toRadians(s.heading());
        double p = Math.toRadians(s.pitch());
        double[] across = add(scale(f[0], Math.sin(h)), scale(f[1], Math.cos(h)));
        return new double[][] {Ecef.fromGeodetic(s.latitude(), s.longitude(), s.height()),
            add(scale(across, Math.cos(p)), scale(f[2], Math.sin(p))),
            add(scale(across, -Math.sin(p)), scale(f[2], Math.cos(p)))};
    }

    // Ground direction the view faces, using the up vector when looking straight down.
    private static double[] flat(double[] dir, double[] up, double[] vertical) {
        double[] a = sub(dir, scale(vertical, dot(dir, vertical)));
        if (norm(a) < 1e-9) {
            a = sub(up, scale(vertical, dot(up, vertical)));
        }
        return unit(a);
    }

    // East, north and up vectors at a point.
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
