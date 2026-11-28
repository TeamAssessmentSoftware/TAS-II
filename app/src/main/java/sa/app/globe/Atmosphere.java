package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.util.Optional;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;

/**
 * A light glow along the globe's horizon: a thin halo round the Earth from space and a faint haze line where the
 * ground meets the sky when the view is tilted. Drawn over the globe image by GlobePane; nothing shows when the
 * horizon is out of view.
 */
final class Atmosphere {

    private static final int POINTS = 180;
    private static final int LAYERS = 7;

    private Atmosphere() {
    }

    static void draw(Graphics2D g, Camera cam) {
        double[] eye = cam.eye();
        double d = Math.sqrt(eye[0] * eye[0] + eye[1] * eye[1] + eye[2] * eye[2]);
        // the Earth's radius under the eye stands in for the ellipsoid along the horizon
        GeoPoint below = Ecef.toGeodetic(eye[0], eye[1], eye[2]);
        double[] ground = Ecef.fromGeodetic(below.latitude(), below.longitude(), 0);
        double r = Math.sqrt(ground[0] * ground[0] + ground[1] * ground[1] + ground[2] * ground[2]);
        if (d <= r * 1.000001) {
            return;
        }
        // the horizon is the circle where lines from the eye graze the sphere
        double[] n = {eye[0] / d, eye[1] / d, eye[2] / d};
        double[] c = {n[0] * r * r / d, n[1] * r * r / d, n[2] * r * r / d};
        double rad = r * Math.sqrt(1 - (r * r) / (d * d));
        double[] u = perpendicular(n);
        double[] v = {n[1] * u[2] - n[2] * u[1], n[2] * u[0] - n[0] * u[2], n[0] * u[1] - n[1] * u[0]};
        Path2D.Double path = new Path2D.Double();
        boolean drawing = false;
        int shown = 0;
        for (int i = 0; i <= POINTS; i++) {
            double t = 2 * Math.PI * i / POINTS;
            double x = c[0] + rad * (Math.cos(t) * u[0] + Math.sin(t) * v[0]);
            double y = c[1] + rad * (Math.cos(t) * u[1] + Math.sin(t) * v[1]);
            double z = c[2] + rad * (Math.cos(t) * u[2] + Math.sin(t) * v[2]);
            Optional<Point2D.Double> p = cam.projectThroughEarth(x, y, z);
            if (p.isEmpty()) {
                drawing = false;
                continue;
            }
            if (drawing) {
                path.lineTo(p.get().x, p.get().y);
            } else {
                path.moveTo(p.get().x, p.get().y);
                drawing = true;
            }
            shown++;
        }
        if (shown < 2) {
            return;
        }
        // as wide as a small share of the globe's apparent size, so the halo looks the same at any distance
        double apparent = cam.height() / 2.0 / Math.tan(Math.toRadians(cam.state().fovY()) / 2) * rad / Math.max(1, d - r);
        float width = (float) Math.max(6, Math.min(34, apparent * 0.035));
        for (int i = LAYERS; i >= 1; i--) {
            float k = i / (float) LAYERS;
            int alpha = Math.round(46 * (1 - k) * (1 - k) + 6);
            g.setStroke(new BasicStroke(width * k * 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(110, 175, 255, alpha));
            g.draw(path);
        }
    }

    // any unit vector at right angles to n
    private static double[] perpendicular(double[] n) {
        double[] a = Math.abs(n[2]) < 0.9 ? new double[] {0, 0, 1} : new double[] {1, 0, 0};
        double[] p = {a[1] * n[2] - a[2] * n[1], a[2] * n[0] - a[0] * n[2], a[0] * n[1] - a[1] * n[0]};
        double len = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
        return new double[] {p[0] / len, p[1] / len, p[2] / len};
    }
}
