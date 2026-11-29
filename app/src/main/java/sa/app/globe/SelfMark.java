package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.MultipleGradientPaint;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.util.Optional;
import sa.core.geo.Geodesy;
import sa.core.geo.GeoPoint;

/** Draws our own position as a shaded cyan ball that grows a pointer while moving and turns gray when stale. */
final class SelfMark {

    private static final Color[] LIVE = {new Color(112, 255, 255), new Color(0, 236, 236), new Color(0, 193, 193)};
    private static final Color[] STALE = {new Color(200, 200, 200), new Color(150, 150, 150), new Color(112, 112, 112)};
    private static final float[] STOPS = {0f, 0.45f, 1f};
    // Pointer corners ahead of the ball, in pixels from its center with the course pointing up.
    private static final double[] NOSE_X = {0, -5, 5};
    private static final double[] NOSE_Y = {-17.5, -10.8, -10.8};

    private SelfMark() {
    }

    /** Paints the mark at a screen point, pointing at a screen angle in degrees, or with no pointer when NaN. */
    static void paint(Graphics2D g0, double x, double y, double angle, boolean stale) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.translate(x, y);
            Color[] colors = stale ? STALE : LIVE;
            if (!Double.isNaN(angle)) {
                Graphics2D n = (Graphics2D) g.create();
                n.rotate(Math.toRadians(angle));
                n.setColor(Color.BLACK);
                n.fill(triangle(NOSE_X, NOSE_Y, 0));
                n.setColor(colors[1]);
                n.fill(triangle(NOSE_X, NOSE_Y, 1.1));
                n.dispose();
            }
            g.setColor(Color.BLACK);
            g.fill(new Ellipse2D.Double(-9.2, -9.2, 18.4, 18.4));
            // Light falls from the upper left, so the ball darkens toward the lower right.
            g.setPaint(new RadialGradientPaint(new Point2D.Double(-2.0, -2.4), 11.2f, STOPS, colors,
                MultipleGradientPaint.CycleMethod.NO_CYCLE));
            g.fill(new Ellipse2D.Double(-8, -8, 16, 16));
        } finally {
            g.dispose();
        }
    }

    /** Draws the accuracy circle on the ground around our position. */
    static void accuracyRing(Graphics2D g0, Surface cam, GeoPoint at, double radius) {
        Path2D.Double path = new Path2D.Double();
        boolean penDown = false;
        for (int i = 0; i <= 72; i++) {
            Optional<Point2D.Double> s = cam.project(Geodesy.direct(at, i * 5.0, radius));
            if (s.isEmpty()) {
                penDown = false;
            } else if (penDown) {
                path.lineTo(s.get().x, s.get().y);
            } else {
                path.moveTo(s.get().x, s.get().y);
                penDown = true;
            }
        }
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(3.5f));
            g.setColor(new Color(0, 0, 0, 110));
            g.draw(path);
            g.setStroke(new BasicStroke(1.5f));
            g.setColor(new Color(0, 255, 255, 220));
            g.draw(path);
        } finally {
            g.dispose();
        }
    }

    /** Screen angle clockwise from up of a course in degrees true at a ground point drawn at a screen point. */
    static double screenAngle(Surface cam, GeoPoint at, double course, Point2D.Double screen) {
        return cam.project(Geodesy.direct(at, course, 50))
            .map(p -> Math.toDegrees(Math.atan2(p.x - screen.x, screen.y - p.y)))
            .orElse(Double.NaN);
    }

    // The triangle shrunk toward its incenter by a margin, so a margin of zero is the triangle itself.
    private static Path2D.Double triangle(double[] xs, double[] ys, double margin) {
        double a = Math.hypot(xs[1] - xs[2], ys[1] - ys[2]);
        double b = Math.hypot(xs[0] - xs[2], ys[0] - ys[2]);
        double c = Math.hypot(xs[0] - xs[1], ys[0] - ys[1]);
        double p = a + b + c;
        double cx = (a * xs[0] + b * xs[1] + c * xs[2]) / p;
        double cy = (a * ys[0] + b * ys[1] + c * ys[2]) / p;
        double area = Math.abs((xs[1] - xs[0]) * (ys[2] - ys[0]) - (xs[2] - xs[0]) * (ys[1] - ys[0])) / 2;
        double k = Math.max(0, 1 - margin / (2 * area / p));
        Path2D.Double t = new Path2D.Double();
        t.moveTo(cx + (xs[0] - cx) * k, cy + (ys[0] - cy) * k);
        t.lineTo(cx + (xs[1] - cx) * k, cy + (ys[1] - cy) * k);
        t.lineTo(cx + (xs[2] - cx) * k, cy + (ys[2] - cy) * k);
        t.closePath();
        return t;
    }
}
