package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.swing.Icon;
import sa.app.model.MapItem;
import sa.app.ui.Icons;
import sa.core.cot.TakGraphics;
import sa.core.cot.TakRoutes;
import sa.core.cot.TakGraphics.Glyph;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;
import sa.engine.Camera;

/** Draws items from other TAK clients as their sender styled them. */
public final class ItemGraphics {

    private static final int RING_STEPS = 96;
    // Longer segments are split to follow the earth's curve.
    private static final double SEGMENT_METERS = 20_000;
    private static final Color OUTLINE = new Color(0, 0, 0, 150);
    // Range fan ring colors, in TAKX's order.
    private static final List<Color> FAN_COLORS = List.of(Color.RED, Color.BLUE, Color.GREEN.darker(),
        Color.ORANGE.darker(), Color.MAGENTA);

    private ItemGraphics() {
    }

    /** Whether closed shapes show their name, which TAKX leaves off unless Show Shape Labels is on. */
    public static volatile boolean showShapeLabels;

    /** Strokes and fills one shape with its title. */
    static void drawShape(Graphics2D g, Surface cam, MapItem item, TakGraphics.Shape s, boolean selected) {
        Color stroke = argb(s.strokeArgb());
        float width = Math.max(1.5f, s.strokeWeight());
        if (s.kind() == TakGraphics.ShapeKind.RANGE_FAN) {
            sa.core.cot.RangeFans.read(item.lastEvent())
                .ifPresent(f -> drawRangeFan(g, cam, item, s.center(), f, stroke, width, selected));
            return;
        }
        for (List<GeoPoint> ring : outlines(s)) {
            Path2D.Double path = project(cam, ring);
            if (path == null) {
                continue;
            }
            if (s.fillArgb() != null && s.closed()) {
                g.setColor(argb(s.fillArgb()));
                g.fill(path);
            }
            if (selected) {
                g.setStroke(new BasicStroke(width + 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(new Color(0x00E5FF));
                g.draw(path);
            }
            g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10, dash(s, width), 0));
            g.setColor(stroke);
            g.draw(path);
        }
        if (isBullseye(item) && !s.rings().isEmpty()) {
            g.setStroke(new BasicStroke(Math.max(1f, width / 2)));
            g.setColor(stroke);
            for (List<GeoPoint> line : bullseyeLines(s.center(), s.rings().get(0).alongMeters())) {
                Path2D.Double path = project(cam, line);
                if (path != null) {
                    g.draw(path);
                }
            }
        }
        if (s.kind() == TakGraphics.ShapeKind.RANGE_BEARING_LINE) {
            List<GeoPoint> l = s.lines().get(0);
            arrowHead(g, cam, l.get(0), l.get(1), stroke);
            Geodesy.Inverse r = Geodesy.inverse(l.get(0), l.get(1));
            String text = rangeBearing(r.distanceMeters(), r.initialBearing(), l.get(0));
            Optional<Point2D.Double> a = cam.project(l.get(0));
            Optional<Point2D.Double> b = cam.project(l.get(1));
            if (a.isPresent() && b.isPresent()) {
                lineTag(g, text, a.get(), b.get());
            }
            return;
        }
        // Routes get checkpoint dots and names.
        if (TakRoutes.isRoute(item.lastEvent())) {
            TakRoutes.read(item.lastEvent()).ifPresent(r -> {
                List<TakRoutes.Point> pts = r.points();
                for (int i = 0; i < pts.size(); i++) {
                    TakRoutes.Point p = pts.get(i);
                    if (!p.checkpoint() && i != 0 && i != pts.size() - 1) {
                        continue;
                    }
                    cam.project(p.at()).ifPresent(xy -> {
                        g.setColor(OUTLINE);
                        g.fill(new Ellipse2D.Double(xy.x - 6, xy.y - 6, 12, 12));
                        g.setColor(stroke);
                        g.fill(new Ellipse2D.Double(xy.x - 4.5, xy.y - 4.5, 9, 9));
                        if (!p.name().isEmpty()) {
                            tag(g, p.name(), xy.x, xy.y + 19);
                        }
                    });
                }
                cam.project(pts.get(0).at()).ifPresent(xy -> tag(g, item.title(), xy.x, xy.y - 10));
            });
            return;
        }
        // Only closed shapes get a center mark and name, and only when shape labels are on.
        if (!s.closed() || !showShapeLabels) {
            return;
        }
        cam.project(s.center()).ifPresent(p -> {
            g.setColor(stroke);
            g.fill(new Ellipse2D.Double(p.x - 3, p.y - 3, 6, 6));
            tag(g, item.title(), p.x, p.y - 8);
        });
    }

    /** Draws a point item's symbol and returns false when the symbol already shows the title. */
    static boolean drawPoint(Graphics2D g, MapItem item, double x, double y) {
        TakGraphics.PointStyle st = item.style();
        Glyph glyph = st == null ? Glyph.FRAME : st.glyph();
        switch (glyph) {
            case SPOT -> {
                g.setColor(argb(st.color()));
                g.fill(new Ellipse2D.Double(x - 7, y - 7, 14, 14));
                g.setColor(OUTLINE);
                g.setStroke(new BasicStroke(1.5f));
                g.draw(new Ellipse2D.Double(x - 7, y - 7, 14, 14));
            }
            case LABEL -> {
                tag(g, item.title(), x, y + 5, argb(st.color()));
                return false;
            }
            case REFERENCE -> {
                referenceBox(g, item.title(), x, y, argb(st.color()), argb(st.textColor()));
                return false;
            }
            case CONTROL_POINT -> {
                g.setStroke(new BasicStroke(4f));
                g.setColor(OUTLINE);
                g.draw(new Ellipse2D.Double(x - 10, y - 10, 20, 20));
                g.setStroke(new BasicStroke(2.5f));
                g.setColor(new Color(0x2ECC40));
                g.draw(new Ellipse2D.Double(x - 10, y - 10, 20, 20));
            }
            case INITIAL_POINT -> {
                g.setStroke(new BasicStroke(4f));
                g.setColor(OUTLINE);
                g.draw(new Rectangle2D.Double(x - 9, y - 9, 18, 18));
                g.setStroke(new BasicStroke(2.5f));
                g.setColor(new Color(0x2F6BFF));
                g.draw(new Rectangle2D.Double(x - 9, y - 9, 18, 18));
            }
            case WAYPOINT -> flag(g, x, y);
            case SENSOR -> badge(g, "videocam", x, y);
            case OBSERVATION_POST -> binoculars(g, x, y);
            case DIGITAL_POINTER -> {
                g.setColor(new Color(0xFF3B30));
                g.setStroke(new BasicStroke(2.5f));
                g.draw(new Ellipse2D.Double(x - 9, y - 9, 18, 18));
                g.draw(new Path2D.Double(new java.awt.geom.Line2D.Double(x - 13, y, x + 13, y)));
                g.draw(new Path2D.Double(new java.awt.geom.Line2D.Double(x, y - 13, x, y + 13)));
            }
            case ICON -> badge(g, iconFor(st.iconPath()), x, y);
            case ALERT -> {
                g.setColor(new Color(255, 40, 40, 90));
                g.fill(new Ellipse2D.Double(x - 20, y - 20, 40, 40));
                g.setColor(new Color(0xE0201B));
                g.fill(new Ellipse2D.Double(x - 13, y - 13, 26, 26));
                Icons.get("sos", 18, Color.WHITE).paintIcon(null, g, (int) Math.round(x - 9), (int) Math.round(y - 9));
            }
            default -> Symbols.frame(g, item.affiliation(), x, y, 20);
        }
        return st == null || !st.hideLabel();
    }

    // Picks one of our icons that matches the sender's iconset file name.
    static String iconFor(String path) {
        String name = path == null ? "" : path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        String[][] keys = {
            {"airport", "airplane", "plane", "aircraft", "jet"}, {"flight"},
            {"heli"}, {"flight"},
            {"boat", "ship", "ferry", "marina", "sail"}, {"sailing"},
            {"camera", "cctv"}, {"photo_camera"},
            {"warning", "caution", "danger", "hazard"}, {"warning"},
            {"hospital", "medic", "health", "first"}, {"emergency_home"},
            {"house", "home", "lodging"}, {"emergency_home"},
            {"radio", "antenna", "tower"}, {"settings_input_antenna"},
            {"flag"}, {"flag"},
            {"star"}, {"star"},
            {"person", "man", "woman", "hiker"}, {"person"},
            {"dog", "pet", "animal"}, {"pets"},
        };
        for (int i = 0; i < keys.length; i += 2) {
            for (String k : keys[i]) {
                if (name.contains(k)) {
                    return keys[i + 1][0];
                }
            }
        }
        return "location_on";
    }

    // Draws a range fan's rings in TAKX's ring colors, its edge and orientation lines, and the distance of each ring.
    private static void drawRangeFan(Graphics2D g, Surface cam, MapItem item, GeoPoint center, sa.core.cot.RangeFans.Fan f,
                                     Color stroke, float width, boolean selected) {
        List<List<GeoPoint>> arcs = sa.core.cot.RangeFans.arcs(center, f);
        for (int i = 0; i < arcs.size(); i++) {
            strokePath(g, project(cam, arcs.get(i)), FAN_COLORS.get(i % FAN_COLORS.size()), width, selected);
        }
        for (List<GeoPoint> edge : sa.core.cot.RangeFans.edges(center, f)) {
            strokePath(g, project(cam, densify(edge, false)), stroke, width, selected);
        }
        List<GeoPoint> line = sa.core.cot.RangeFans.orientationLine(center, f);
        if (!line.isEmpty()) {
            strokePath(g, project(cam, densify(line, false)), Color.WHITE, width, selected);
        }
        if (f.rangeValues()) {
            for (double r : f.ranges()) {
                cam.project(Geodesy.direct(center, f.orientation(), r))
                    .ifPresent(p -> tagBox(g, Shapes.distance(r), p.x, p.y));
            }
        }
        cam.project(center).ifPresent(p -> {
            g.setColor(OUTLINE);
            g.fill(new Ellipse2D.Double(p.x - 6, p.y - 6, 12, 12));
            g.setColor(new Color(0x2F7DFF));
            g.fill(new Ellipse2D.Double(p.x - 4.5, p.y - 4.5, 9, 9));
            tag(g, item.title(), p.x, p.y - 10);
        });
    }

    private static void strokePath(Graphics2D g, Path2D.Double path, Color color, float width, boolean selected) {
        if (path == null) {
            return;
        }
        g.setStroke(new BasicStroke(width + 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(selected ? new Color(0x00E5FF) : OUTLINE);
        g.draw(path);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(color);
        g.draw(path);
    }

    /** Detail element that marks a range and bearing circle as a bullseye. */
    public static final String BULLSEYE_TAG = "__bullseye";

    /** Whether an item is a range and bearing circle drawn as a bullseye. */
    public static boolean isBullseye(MapItem item) {
        return item.lastEvent() != null && item.lastEvent().detailChild(BULLSEYE_TAG).isPresent();
    }

    /** Spokes every 30 degrees and a north arrow for a bullseye of the given radius. */
    public static List<List<GeoPoint>> bullseyeLines(GeoPoint center, double radius) {
        List<List<GeoPoint>> out = new ArrayList<>();
        for (int bearing = 30; bearing < 360; bearing += 30) {
            out.add(List.of(center, sa.core.geo.Geodesy.direct(center, bearing, radius)));
        }
        GeoPoint tip = sa.core.geo.Geodesy.direct(center, 0, radius * 1.15);
        out.add(List.of(center, tip));
        out.add(List.of(sa.core.geo.Geodesy.direct(tip, 150, radius * 0.08), tip,
            sa.core.geo.Geodesy.direct(tip, 210, radius * 0.08)));
        return out;
    }

    /** The lines a shape draws, projected to the screen, for finding what a click landed on. */
    static List<Path2D.Double> screenLines(Surface cam, MapItem item, TakGraphics.Shape s) {
        List<List<GeoPoint>> lines = s.kind() == TakGraphics.ShapeKind.RANGE_FAN
            ? sa.core.cot.RangeFans.read(item.lastEvent()).map(f -> sa.core.cot.RangeFans.lines(s.center(), f))
                .orElse(List.of())
            : outlines(s);
        List<Path2D.Double> out = new ArrayList<>();
        for (List<GeoPoint> line : lines) {
            Path2D.Double path = project(cam, line);
            if (path != null) {
                out.add(path);
            }
        }
        return out;
    }

    /** The lines that outline a shape on the ground, with circles and ellipses as rings of points. */
    public static List<List<GeoPoint>> outlines(TakGraphics.Shape s) {
        List<List<GeoPoint>> out = new ArrayList<>();
        switch (s.kind()) {
            case CIRCLE, RANGE_BEARING_CIRCLE, ELLIPSE -> s.rings().forEach(r -> out.add(ring(s.center(), r)));
            case POLYGON, RECTANGLE -> s.lines().forEach(l -> out.add(densify(l, true)));
            default -> s.lines().forEach(l -> out.add(densify(l, false)));
        }
        return out;
    }

    private static List<GeoPoint> ring(GeoPoint c, TakGraphics.Ring r) {
        List<GeoPoint> out = new ArrayList<>(RING_STEPS + 1);
        double rot = Math.toRadians(r.bearingDegrees());
        for (int i = 0; i <= RING_STEPS; i++) {
            double t = 2 * Math.PI * i / RING_STEPS;
            double along = r.alongMeters() * Math.cos(t);
            double across = r.acrossMeters() * Math.sin(t);
            double east = along * Math.sin(rot) + across * Math.cos(rot);
            double north = along * Math.cos(rot) - across * Math.sin(rot);
            out.add(Geodesy.direct(c, Math.toDegrees(Math.atan2(east, north)), Math.hypot(east, north)));
        }
        return out;
    }

    private static List<GeoPoint> densify(List<GeoPoint> pts, boolean close) {
        List<GeoPoint> out = new ArrayList<>();
        int n = pts.size();
        // Skip the closing segment when the first vertex is repeated.
        boolean repeats = n > 1 && pts.get(0).latitude() == pts.get(n - 1).latitude()
            && pts.get(0).longitude() == pts.get(n - 1).longitude();
        int segments = close && !repeats ? n : n - 1;
        for (int i = 0; i < segments; i++) {
            GeoPoint a = pts.get(i);
            GeoPoint b = pts.get((i + 1) % n);
            Geodesy.Inverse r = Geodesy.inverse(a, b);
            int steps = Math.max(1, (int) Math.ceil(r.distanceMeters() / SEGMENT_METERS));
            for (int k = 0; k < steps; k++) {
                out.add(k == 0 ? a : Geodesy.direct(a, r.initialBearing(), r.distanceMeters() * k / steps));
            }
        }
        if (n > 0) {
            out.add(close && !repeats ? pts.get(0) : pts.get(n - 1));
        }
        return out;
    }

    static Path2D.Double project(Surface cam, List<GeoPoint> pts) {
        Path2D.Double path = new Path2D.Double();
        boolean penDown = false;
        boolean any = false;
        for (GeoPoint p : pts) {
            Optional<Point2D.Double> s = cam.project(p);
            if (s.isEmpty()) {
                penDown = false;
                continue;
            }
            if (penDown) {
                path.lineTo(s.get().x, s.get().y);
            } else {
                path.moveTo(s.get().x, s.get().y);
                penDown = true;
            }
            any = true;
        }
        return any ? path : null;
    }

    private static float[] dash(TakGraphics.Shape s, float width) {
        return switch (s.strokeStyle()) {
            case DASHED -> new float[] {width * 4, width * 3};
            case DOTTED -> new float[] {width, width * 2.5f};
            default -> null;
        };
    }

    /** Bloodhound line color while the target is far. */
    public static volatile Color bloodhoundColor = new Color(0xFF9800);
    /** Range in meters under which the bloodhound line turns yellow, or 0 for never. */
    public static volatile double bloodhoundOuter;
    /** Range in meters under which the bloodhound line turns red, or 0 for never. */
    public static volatile double bloodhoundInner;

    /** Draws the Bloodhound line with range and bearing. */
    static void drawBloodhound(Graphics2D g, Surface cam, GeoPoint from, GeoPoint to) {
        double range = Geodesy.inverse(from, to).distanceMeters();
        Color orange = bloodhoundInner > 0 && range <= bloodhoundInner ? new Color(0xFF3B30)
            : bloodhoundOuter > 0 && range <= bloodhoundOuter ? new Color(0xFFEB3B) : bloodhoundColor;
        Path2D.Double path = project(cam, densify(List.of(from, to), false));
        if (path != null) {
            g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(OUTLINE);
            g.draw(path);
            g.setStroke(new BasicStroke(3, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10, new float[] {12, 8}, 0));
            g.setColor(orange);
            g.draw(path);
        }
        arrowHead(g, cam, from, to, orange);
        Geodesy.Inverse r = Geodesy.inverse(from, to);
        GeoPoint mid = Geodesy.direct(from, r.initialBearing(), r.distanceMeters() / 2);
        String text = Shapes.distance(r.distanceMeters()) + "  " + sa.core.geo.Units.bearing(r.initialBearing(), from, false);
        cam.project(mid).ifPresent(p -> tagBox(g, text, p.x, p.y));
    }

    private static void arrowHead(Graphics2D g, Surface cam, GeoPoint from, GeoPoint to, Color color) {
        Optional<Point2D.Double> a = cam.project(from);
        Optional<Point2D.Double> b = cam.project(to);
        if (a.isEmpty() || b.isEmpty()) {
            return;
        }
        double ang = Math.atan2(b.get().y - a.get().y, b.get().x - a.get().x);
        Path2D.Double head = new Path2D.Double();
        head.moveTo(b.get().x - 14 * Math.cos(ang - 0.45), b.get().y - 14 * Math.sin(ang - 0.45));
        head.lineTo(b.get().x, b.get().y);
        head.lineTo(b.get().x - 14 * Math.cos(ang + 0.45), b.get().y - 14 * Math.sin(ang + 0.45));
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(color);
        g.draw(head);
    }

    private static void flag(Graphics2D g, double x, double y) {
        Path2D.Double cloth = new Path2D.Double();
        cloth.moveTo(x - 6, y - 12);
        cloth.lineTo(x + 9, y - 7);
        cloth.lineTo(x - 6, y - 2);
        cloth.closePath();
        g.setStroke(new BasicStroke(2.5f));
        g.setColor(OUTLINE);
        g.draw(new java.awt.geom.Line2D.Double(x - 6, y - 12, x - 6, y + 10));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.6f));
        g.draw(new java.awt.geom.Line2D.Double(x - 6, y - 12, x - 6, y + 10));
        g.setColor(new Color(0x2ECC40));
        g.fill(cloth);
        g.setColor(OUTLINE);
        g.setStroke(new BasicStroke(1f));
        g.draw(cloth);
    }

    private static void binoculars(Graphics2D g, double x, double y) {
        g.setColor(new Color(30, 30, 30, 200));
        g.fill(new RoundRectangle2D.Double(x - 13, y - 9, 26, 18, 8, 8));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2f));
        g.draw(new Ellipse2D.Double(x - 10, y - 3, 8, 8));
        g.draw(new Ellipse2D.Double(x + 2, y - 3, 8, 8));
        g.fill(new Rectangle2D.Double(x - 8, y - 7, 4, 5));
        g.fill(new Rectangle2D.Double(x + 4, y - 7, 4, 5));
        g.fill(new Rectangle2D.Double(x - 2, y - 1, 4, 3));
    }

    // Icon on a dark disc.
    private static void badge(Graphics2D g, String icon, double x, double y) {
        g.setColor(new Color(30, 30, 30, 200));
        g.fill(new Ellipse2D.Double(x - 12, y - 12, 24, 24));
        Icon i = Icons.get(icon, 18, Color.WHITE);
        i.paintIcon(null, g, (int) Math.round(x - 9), (int) Math.round(y - 9));
    }

    private static void referenceBox(Graphics2D g, String text, double x, double y, Color bg, Color fg) {
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(text) + 10;
        int h = fm.getHeight() + 2;
        Rectangle2D.Double box = new Rectangle2D.Double(x - w / 2.0, y - h / 2.0, w, h);
        g.setColor(bg);
        g.fill(box);
        g.setColor(OUTLINE);
        g.setStroke(new BasicStroke(1f));
        g.draw(box);
        g.setColor(fg);
        g.drawString(text, (int) (x - w / 2.0 + 5), (int) (y + fm.getAscent() / 2.0 - 1));
    }

    private static void tag(Graphics2D g, String text, double cx, double baseline) {
        tag(g, text, cx, baseline, Color.WHITE);
    }

    private static void tag(Graphics2D g, String text, double cx, double baseline, Color color) {
        if (text == null || text.isEmpty()) {
            return;
        }
        FontMetrics fm = g.getFontMetrics();
        int x = (int) (cx - fm.stringWidth(text) / 2.0);
        g.setColor(new Color(0, 0, 0, 170));
        g.drawString(text, x + 1, (int) baseline + 1);
        g.setColor(color);
        g.drawString(text, x, (int) baseline);
    }

    /** Range and bearing from a start point with one decimal, as written along lines. */
    static String rangeBearing(double meters, double bearing, GeoPoint from) {
        return sa.core.geo.Units.distance(meters) + "  " + sa.core.geo.Units.bearing(bearing, from, true);
    }

    // Outlined text laid along a line between two screen points and kept upright.
    private static void lineTag(Graphics2D g, String text, Point2D.Double a, Point2D.Double b) {
        double angle = Math.atan2(b.y - a.y, b.x - a.x);
        if (angle > Math.PI / 2 || angle < -Math.PI / 2) {
            angle += Math.PI;
        }
        java.awt.geom.AffineTransform saved = g.getTransform();
        g.translate((a.x + b.x) / 2, (a.y + b.y) / 2);
        g.rotate(angle);
        FontMetrics fm = g.getFontMetrics();
        java.awt.Shape glyphs = g.getFont().createGlyphVector(g.getFontRenderContext(), text)
            .getOutline(-fm.stringWidth(text) / 2f, -6f);
        g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Color.BLACK);
        g.draw(glyphs);
        g.setColor(Color.WHITE);
        g.fill(glyphs);
        g.setTransform(saved);
    }

    // Label text on a dark plate.
    private static void tagBox(Graphics2D g, String text, double cx, double cy) {
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(text) + 8;
        int h = fm.getHeight();
        g.setColor(new Color(0, 0, 0, 190));
        g.fill(new RoundRectangle2D.Double(cx - w / 2.0, cy - h / 2.0, w, h, 6, 6));
        g.setColor(Color.WHITE);
        g.drawString(text, (int) (cx - w / 2.0 + 4), (int) (cy + fm.getAscent() / 2.0 - 1));
    }

    private static Color argb(Integer v) {
        int c = v == null ? 0xFFFFFFFF : v;
        return new Color(c, true);
    }
}
