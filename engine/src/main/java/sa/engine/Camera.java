package sa.engine;

import java.awt.geom.Point2D;
import java.util.Optional;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.core.geo.Wgs84;

/** Camera fixed for one frame, in ECEF meters. */
public final class Camera {

    private final CameraState state;
    private final int width;
    private final int height;
    private final Vector3d eye;
    private final Vector3d dir;
    private final Vector3d up;
    private final Vector3d right;
    private final double tanHalfX;
    private final double tanHalfY;
    private final double near;
    private final double ground;
    private final double far;
    private final Matrix4d view;
    private final Matrix4d projection;

    public Camera(CameraState state, int width, int height) {
        this(state, width, height, 0);
    }

    /** Camera whose near plane suits an eye this high above ground of the given height. */
    public Camera(CameraState state, int width, int height, double groundHeight) {
        this.state = state;
        this.ground = groundHeight;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        double[] e = Ecef.fromGeodetic(state.latitude(), state.longitude(), state.height());
        eye = new Vector3d(e[0], e[1], e[2]);

        double lat = Math.toRadians(state.latitude());
        double lon = Math.toRadians(state.longitude());
        Vector3d east = new Vector3d(-Math.sin(lon), Math.cos(lon), 0);
        Vector3d north = new Vector3d(-Math.sin(lat) * Math.cos(lon), -Math.sin(lat) * Math.sin(lon), Math.cos(lat));
        Vector3d upLocal = new Vector3d(Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat));
        double h = Math.toRadians(state.heading());
        double p = Math.toRadians(state.pitch());
        Vector3d forwardFlat = new Vector3d(east).mul(Math.sin(h)).add(new Vector3d(north).mul(Math.cos(h)));
        dir = new Vector3d(forwardFlat).mul(Math.cos(p)).add(new Vector3d(upLocal).mul(Math.sin(p))).normalize();
        up = new Vector3d(forwardFlat).mul(-Math.sin(p)).add(new Vector3d(upLocal).mul(Math.cos(p))).normalize();
        right = new Vector3d(dir).cross(up).normalize();

        double fovY = Math.toRadians(state.fovY());
        tanHalfY = Math.tan(fovY / 2);
        tanHalfX = tanHalfY * this.width / this.height;

        // Far plane past the horizon so tall content still draws.
        double horizon = Math.sqrt(state.height() * (2 * Wgs84.A + state.height()));
        far = horizon * 1.5 + 200_000;
        // Near plane from the height above the ground, so close terrain is never cut away.
        near = Math.max(0.2, Math.min((state.height() - Math.max(0, groundHeight)) * 0.01, 1000));
        view = new Matrix4d().lookAt(eye.x, eye.y, eye.z, eye.x + dir.x, eye.y + dir.y, eye.z + dir.z, up.x, up.y, up.z);
        projection = new Matrix4d().perspective(fovY, (double) this.width / this.height, near, far);
    }

    public CameraState state() {
        return state;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Ground height under the eye that the near plane allows for. */
    public double groundHeight() {
        return ground;
    }

    public double near() {
        return near;
    }

    public double far() {
        return far;
    }

    public Matrix4d view() {
        return new Matrix4d(view);
    }

    public Matrix4d projection() {
        return new Matrix4d(projection);
    }

    /** View state packed into an array for Cesium. */
    public double[] viewStateArray() {
        return new double[] {
            eye.x, eye.y, eye.z, dir.x, dir.y, dir.z, up.x, up.y, up.z,
            width, height, 2 * Math.atan(tanHalfX), 2 * Math.atan(tanHalfY),
        };
    }

    /** Screen position of an ECEF point, or empty when it is behind the camera or over the horizon. */
    public Optional<Point2D.Double> project(double x, double y, double z) {
        double rx = x - eye.x;
        double ry = y - eye.y;
        double rz = z - eye.z;
        double depth = rx * dir.x + ry * dir.y + rz * dir.z;
        if (depth <= near) {
            return Optional.empty();
        }
        if (isOccludedByEarth(x, y, z)) {
            return Optional.empty();
        }
        double sx = (rx * right.x + ry * right.y + rz * right.z) / (depth * tanHalfX);
        double sy = (rx * up.x + ry * up.y + rz * up.z) / (depth * tanHalfY);
        return Optional.of(new Point2D.Double((sx + 1) / 2 * width, (1 - sy) / 2 * height));
    }

    /** Screen position of an ECEF point in front of the camera, even when the Earth hides it. */
    public Optional<Point2D.Double> projectThroughEarth(double x, double y, double z) {
        double rx = x - eye.x;
        double ry = y - eye.y;
        double rz = z - eye.z;
        double depth = rx * dir.x + ry * dir.y + rz * dir.z;
        if (depth <= near) {
            return Optional.empty();
        }
        double sx = (rx * right.x + ry * right.y + rz * right.z) / (depth * tanHalfX);
        double sy = (rx * up.x + ry * up.y + rz * up.z) / (depth * tanHalfY);
        return Optional.of(new Point2D.Double((sx + 1) / 2 * width, (1 - sy) / 2 * height));
    }

    public Optional<Point2D.Double> project(GeoPoint p) {
        double[] v = Ecef.fromGeodetic(p.latitude(), p.longitude(), p.hasHeight() ? p.heightHae() : 0);
        return project(v[0], v[1], v[2]);
    }

    /** Where the ray through a pixel meets the ellipsoid, if it does. */
    public Optional<GeoPoint> pickEllipsoid(double px, double py) {
        return pickAtHeight(px, py, 0);
    }

    /** Point under a pixel on the ellipsoid raised by a height, or empty when the ray misses it. */
    public Optional<GeoPoint> pickAtHeight(double px, double py, double h) {
        double[] d = rayDirection(px, py);
        double a2 = (Wgs84.A + h) * (Wgs84.A + h);
        double b2 = (Wgs84.B + h) * (Wgs84.B + h);
        double qa = (d[0] * d[0] + d[1] * d[1]) / a2 + d[2] * d[2] / b2;
        double qb = 2 * ((eye.x * d[0] + eye.y * d[1]) / a2 + eye.z * d[2] / b2);
        double qc = (eye.x * eye.x + eye.y * eye.y) / a2 + eye.z * eye.z / b2 - 1;
        double disc = qb * qb - 4 * qa * qc;
        if (disc < 0) {
            return Optional.empty();
        }
        double t = (-qb - Math.sqrt(disc)) / (2 * qa);
        if (t < 0) {
            return Optional.empty();
        }
        GeoPoint g = Ecef.toGeodetic(eye.x + d[0] * t, eye.y + d[1] * t, eye.z + d[2] * t);
        return Optional.of(GeoPoint.of(g.latitude(), g.longitude()).withHeight(h));
    }

    public double[] rayDirection(double px, double py) {
        double nx = 2 * px / width - 1;
        double ny = 1 - 2 * py / height;
        Vector3d d = new Vector3d(dir)
            .add(new Vector3d(right).mul(nx * tanHalfX))
            .add(new Vector3d(up).mul(ny * tanHalfY))
            .normalize();
        return new double[] {d.x, d.y, d.z};
    }

    public double[] eye() {
        return new double[] {eye.x, eye.y, eye.z};
    }

    /** Meters per pixel at the center of the view, on the ground. */
    public double groundResolution() {
        return pickAtHeight(width / 2.0, height / 2.0, Math.max(0, ground))
            .map(g -> {
                double[] p = Ecef.fromGeodetic(g.latitude(), g.longitude(), g.heightHae());
                double dist = Math.sqrt(Math.pow(p[0] - eye.x, 2) + Math.pow(p[1] - eye.y, 2) + Math.pow(p[2] - eye.z, 2));
                return 2 * dist * tanHalfY / height;
            })
            .orElse(Double.NaN);
    }

    // Horizon test on the ellipsoid scaled to a unit sphere.
    private boolean isOccludedByEarth(double x, double y, double z) {
        double ex = eye.x / Wgs84.A;
        double ey = eye.y / Wgs84.A;
        double ez = eye.z / Wgs84.B;
        double px = x / Wgs84.A;
        double py = y / Wgs84.A;
        double pz = z / Wgs84.B;
        double vhMagSq = ex * ex + ey * ey + ez * ez - 1;
        if (vhMagSq <= 0) {
            return false;
        }
        double vtx = px - ex;
        double vty = py - ey;
        double vtz = pz - ez;
        double vtDotVc = -(vtx * ex + vty * ey + vtz * ez);
        double vtMagSq = vtx * vtx + vty * vty + vtz * vtz;
        return vtDotVc > vhMagSq && vtDotVc * vtDotVc / vtMagSq > vhMagSq;
    }
}
