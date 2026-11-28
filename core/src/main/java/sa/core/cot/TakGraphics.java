package sa.core.cot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/**
 * Reads how ATAK, WinTAK and TAKX describe an item's look on the map, so the globe draws a received item
 * the way its sender drew it: drawn shapes (u-d-*, u-rb-a, u-r-b-*) with their outline and colours, and
 * the style of a point (spot map dot, text label, reference point, mission point, iconset icon).
 * Colours are ARGB ints as TAK sends them. The formats were read off ATAK 5.6 traffic.
 */
public final class TakGraphics {

    /** The drawing tools' shapes, by their CoT type. */
    public enum ShapeKind {
        /** u-d-f with open ends */
        POLYLINE,
        /** u-d-f whose last vertex repeats the first */
        POLYGON,
        /** u-d-r, four corners */
        RECTANGLE,
        /** u-d-c-c, one or more rings */
        CIRCLE,
        /** u-d-c-e */
        ELLIPSE,
        /** u-d-f-m, strokes carried as nested u-d-f events */
        FREEHAND,
        /** u-rb-a, from the event point along a range and true bearing */
        RANGE_BEARING_LINE,
        /** u-r-b-c-c */
        RANGE_BEARING_CIRCLE
    }

    public enum StrokeStyle { SOLID, DASHED, DOTTED }

    /** One ring of a circle or ellipse: half-axis along the bearing and half-axis across it, in metres. */
    public record Ring(double alongMetres, double acrossMetres, double bearingDegrees) {
    }

    /**
     * A drawn shape. {@code lines} holds the vertices of each stroke (one for most shapes, several for
     * freehand); {@code rings} holds circles and ellipses around {@code centre}.
     */
    public record Shape(ShapeKind kind, GeoPoint centre, List<List<GeoPoint>> lines, List<Ring> rings,
                        int strokeArgb, float strokeWeight, StrokeStyle strokeStyle, Integer fillArgb,
                        boolean labelsOn) {
        public Shape {
            lines = lines.stream().map(List::copyOf).toList();
            rings = List.copyOf(rings);
        }

        public boolean closed() {
            return kind != ShapeKind.POLYLINE && kind != ShapeKind.FREEHAND && kind != ShapeKind.RANGE_BEARING_LINE;
        }
    }

    /** How a point item is drawn. */
    public enum Glyph {
        /** MIL-STD-2525 affiliation frame from the CoT type */
        FRAME,
        /** spot map dot in {@code color} */
        SPOT,
        /** spot map text label: the title alone, in {@code color} */
        LABEL,
        /** reference point: the title in a box of {@code color}, text in {@code textColor} */
        REFERENCE,
        CONTROL_POINT,
        INITIAL_POINT,
        WAYPOINT,
        SENSOR,
        OBSERVATION_POST,
        DIGITAL_POINTER,
        /** an icon from a user iconset, named by {@code iconPath} */
        ICON,
        /** an emergency beacon (911, In Contact, Ring The Bell, Geo-fence Breached), drawn red */
        ALERT
    }

    public record PointStyle(Glyph glyph, Integer color, Integer textColor, String iconPath, boolean hideLabel) {
    }

    private static final int WHITE = 0xFFFFFFFF;

    private TakGraphics() {
    }

    /** The shape this event draws, or empty for anything that is a point. */
    public static Optional<Shape> shape(CotEvent e) {
        String t = e.type();
        GeoPoint centre = GeoPoint.of(e.lat(), e.lon());
        int stroke = color(e, "strokeColor").or(() -> color(e, "color")).orElse(WHITE);
        float weight = (float) number(e, "strokeWeight", 3);
        StrokeStyle style = strokeStyle(e);
        Integer fill = color(e, "fillColor").orElse(null);
        boolean labels = e.detailChild("labels_on").map(l -> "true".equals(l.attr("value"))).orElse(false);
        return switch (t) {
            // a route draws as its line in the route's own colour and weight
            case TakRoutes.TYPE -> TakRoutes.read(e).map(r -> new Shape(ShapeKind.POLYLINE, r.points().get(0).at(),
                List.of(r.line()), List.of(), r.colorArgb(), r.strokeWeight(), StrokeStyle.SOLID, null, false));
            case "u-d-f" -> {
                List<GeoPoint> pts = linkPoints(e.detail());
                if (pts.size() < 2) {
                    yield Optional.empty();
                }
                boolean closed = pts.size() > 3 && same(pts.get(0), pts.get(pts.size() - 1));
                yield Optional.of(new Shape(closed ? ShapeKind.POLYGON : ShapeKind.POLYLINE, centre, List.of(pts),
                    List.of(), stroke, weight, style, closed ? fill : null, labels));
            }
            case "u-d-r" -> {
                List<GeoPoint> pts = linkPoints(e.detail());
                yield pts.size() < 4 ? Optional.empty() : Optional.of(new Shape(ShapeKind.RECTANGLE, centre,
                    List.of(pts.subList(0, 4)), List.of(), stroke, weight, style, fill, labels));
            }
            case "u-d-c-c", "u-r-b-c-c" -> {
                List<Ring> rings = rings(e);
                yield rings.isEmpty() ? Optional.empty() : Optional.of(new Shape(
                    t.equals("u-d-c-c") ? ShapeKind.CIRCLE : ShapeKind.RANGE_BEARING_CIRCLE, centre, List.of(),
                    rings, stroke, weight, style, fill, labels));
            }
            case "u-d-c-e" -> {
                List<Ring> rings = rings(e);
                yield rings.isEmpty() ? Optional.empty()
                    : Optional.of(new Shape(ShapeKind.ELLIPSE, centre, List.of(), rings, stroke, weight, style, fill, labels));
            }
            case "u-d-f-m" -> {
                List<CotEvent> strokes = freehandStrokes(e);
                if (strokes.isEmpty()) {
                    yield Optional.empty();
                }
                // the outer event's strokeColor is not what ATAK draws: each stroke carries its own colour,
                // and the outer <color> repeats it
                CotEvent first = strokes.get(0);
                int ink = color(first, "strokeColor").or(() -> color(e, "color")).orElse(stroke);
                float inkWeight = (float) number(first, "strokeWeight", weight);
                List<List<GeoPoint>> lines = strokes.stream().map(x -> linkPoints(x.detail())).toList();
                yield Optional.of(new Shape(ShapeKind.FREEHAND, lines.get(0).get(0), lines, List.of(), ink,
                    inkWeight, strokeStyle(first), null, labels));
            }
            case "u-rb-a" -> {
                double range = number(e, "range", Double.NaN);
                double bearing = number(e, "bearing", Double.NaN);
                if (!(range > 0) || Double.isNaN(bearing)) {
                    yield Optional.empty();
                }
                GeoPoint end = Geodesy.direct(centre, bearing, range);
                yield Optional.of(new Shape(ShapeKind.RANGE_BEARING_LINE, centre, List.of(List.of(centre, end)),
                    List.of(), stroke, weight, style, null, labels));
            }
            default -> Optional.empty();
        };
    }

    /** How the point is drawn; anything unrecognised falls back to its affiliation frame. */
    public static PointStyle pointStyle(CotEvent e) {
        String t = e.type();
        boolean hide = e.detailChild("hideLabel").isPresent();
        Integer color = color(e, "color").orElse(null);
        if (t.startsWith("b-a-")) {
            return new PointStyle(Glyph.ALERT, 0xFFFF0000, null, null, false);
        }
        String icon = e.detailChild("usericon").map(u -> u.attr("iconsetpath")).orElse("");
        Optional<XmlElement> ref = e.detailChild("__refpoint");
        if (ref.isPresent()) {
            return new PointStyle(Glyph.REFERENCE, parseColor(ref.get().attr("bgColor")).orElse(0xFF0000FF),
                parseColor(ref.get().attr("fontColor")).orElse(WHITE), null, false);
        }
        if (icon.startsWith("COT_MAPPING_SPOTMAP/")) {
            String last = icon.substring(icon.lastIndexOf('/') + 1);
            if (last.equals("LABEL")) {
                return new PointStyle(Glyph.LABEL, color == null ? WHITE : color, null, null, false);
            }
            return new PointStyle(Glyph.SPOT, parseColor(last).orElse(color == null ? WHITE : color), null, null, hide);
        }
        if (!icon.isEmpty() && !icon.startsWith("COT_MAPPING_2525")) {
            return new PointStyle(Glyph.ICON, color, null, icon, hide);
        }
        Glyph g = switch (t) {
            case "b-m-p-s-m" -> Glyph.SPOT;
            case "b-m-p-c-cp" -> Glyph.CONTROL_POINT;
            case "b-m-p-c-ip" -> Glyph.INITIAL_POINT;
            case "b-m-p-s-p-loc" -> Glyph.SENSOR;
            case "b-m-p-s-p-op" -> Glyph.OBSERVATION_POST;
            case "b-m-p-s-p-i" -> Glyph.DIGITAL_POINTER;
            default -> t.startsWith("b-m-p-w") ? Glyph.WAYPOINT : Glyph.FRAME;
        };
        if (g == Glyph.SPOT && color == null) {
            color = WHITE;
        }
        return new PointStyle(g, color, null, null, hide);
    }

    /** Every {@code <link point="lat,lon[,hae]"/>} in order, as a shape's vertices. */
    static List<GeoPoint> linkPoints(XmlElement detail) {
        List<GeoPoint> out = new ArrayList<>();
        for (XmlElement c : detail.children()) {
            String p = c.name().equals("link") ? c.attr("point") : null;
            if (p == null) {
                continue;
            }
            String[] f = p.split(",");
            try {
                double lat = Double.parseDouble(f[0].trim());
                double lon = Double.parseDouble(f[1].trim());
                double hae = f.length > 2 ? Double.parseDouble(f[2].trim()) : Double.NaN;
                if (lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) {
                    out.add(new GeoPoint(lat, lon, hae));
                }
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException ex) {
                // one bad vertex is skipped; the rest of the shape still draws
            }
        }
        return out;
    }

    // circles put the radius in major and minor; ellipses give full axis lengths, with swapAxis turning
    // the stored angle back by 90 degrees so the long side keeps its place
    private static List<Ring> rings(CotEvent e) {
        List<Ring> out = new ArrayList<>();
        boolean circle = !e.type().equals("u-d-c-e");
        XmlElement shape = e.detailChild("shape").orElse(null);
        if (shape == null) {
            return out;
        }
        for (XmlElement el : shape.children()) {
            if (!el.name().equals("ellipse")) {
                continue;
            }
            double major = parse(el.attr("major"), 0);
            double minor = parse(el.attr("minor"), 0);
            double angle = parse(el.attr("angle"), 0);
            if (!(major > 0) || !(minor > 0)) {
                continue;
            }
            if (circle) {
                out.add(new Ring(major, minor, 0));
                continue;
            }
            if ("true".equals(el.attr("swapAxis"))) {
                double t = major;
                major = minor;
                minor = t;
                angle = Geodesy.normalizeBearing(angle - 90);
            }
            out.add(new Ring(major / 2, minor / 2, angle));
        }
        return out;
    }

    // each <link line="..."> carries one stroke as a complete u-d-f event in escaped XML
    private static List<CotEvent> freehandStrokes(CotEvent e) {
        List<CotEvent> out = new ArrayList<>();
        for (XmlElement c : e.detail().children()) {
            String xml = c.name().equals("link") ? c.attr("line") : null;
            if (xml == null) {
                continue;
            }
            try {
                CotEvent stroke = CotXml.parse(xml);
                if (linkPoints(stroke.detail()).size() >= 2) {
                    out.add(stroke);
                }
            } catch (CotFormatException ex) {
                // a stroke that does not parse is left out; the other strokes still draw
            }
        }
        return out;
    }

    private static Optional<Integer> color(CotEvent e, String element) {
        return e.detailChild(element).flatMap(c -> parseColor(c.attr("value") != null ? c.attr("value") : c.attr("argb")));
    }

    private static Optional<Integer> parseColor(String s) {
        if (s == null || s.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of((int) Long.parseLong(s.trim()));
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private static StrokeStyle strokeStyle(CotEvent e) {
        String s = e.detailChild("strokeStyle").map(x -> x.attr("value")).orElse("solid");
        return switch (s == null ? "" : s.toLowerCase(Locale.ROOT)) {
            case "dashed" -> StrokeStyle.DASHED;
            case "dotted" -> StrokeStyle.DOTTED;
            default -> StrokeStyle.SOLID;
        };
    }

    private static double number(CotEvent e, String element, double fallback) {
        return e.detailChild(element).map(x -> parse(x.attr("value"), fallback)).orElse(fallback);
    }

    private static double parse(String s, double fallback) {
        if (s == null) {
            return fallback;
        }
        try {
            double v = Double.parseDouble(s.trim());
            return Double.isFinite(v) ? v : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static boolean same(GeoPoint a, GeoPoint b) {
        return Math.abs(a.latitude() - b.latitude()) < 1e-9 && Math.abs(a.longitude() - b.longitude()) < 1e-9;
    }
}
