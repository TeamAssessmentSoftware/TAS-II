package sa.app.globe;

import java.awt.Color;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import sa.app.model.Drawings;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.TakGraphics;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Turns finished drawings into TAK items. */
public final class DrawnShapes {

    /** Default fill opacity. */
    private static final int FILL_ALPHA = 0x96;

    private DrawnShapes() {
    }

    /** Returns the CoT event for a finished drawing, or empty for local-only kinds. */
    public static Optional<CotEvent> toCot(String uid, Drawings.Kind kind, boolean freehand, List<GeoPoint> pts,
                                           String title, Color color, CotBuilders.Identity me, Instant now) {
        return toCot(uid, kind, freehand, pts, title, color, null, me, now);
    }

    /** Returns the CoT event for a finished drawing with its own fill color, or empty for local-only kinds. */
    public static Optional<CotEvent> toCot(String uid, Drawings.Kind kind, boolean freehand, List<GeoPoint> pts,
                                           String title, Color color, Color fillColor, CotBuilders.Identity me,
                                           Instant now) {
        if (pts.isEmpty()) {
            return Optional.empty();
        }
        int stroke = color.getRGB();
        int fill = fillColor != null ? fillColor.getRGB() : (FILL_ALPHA << 24) | (stroke & 0xFFFFFF);
        GeoPoint first = pts.get(0);
        TakGraphics.Shape shape = switch (kind) {
            case POLYLINE -> pts.size() < 2 ? null : freehand
                ? shape(TakGraphics.ShapeKind.FREEHAND, first, List.of(pts), List.of(), stroke, null)
                : shape(TakGraphics.ShapeKind.POLYLINE, middle(pts), List.of(pts), List.of(), stroke, null);
            case POLYGON -> pts.size() < 3 ? null
                : shape(TakGraphics.ShapeKind.POLYGON, middle(pts), List.of(pts), List.of(), stroke, fill);
            case RECTANGLE, SQUARE -> {
                if (pts.size() < 2) {
                    yield null;
                }
                List<GeoPoint> corners = Shapes.box(pts.get(0), pts.get(1), kind == Drawings.Kind.SQUARE);
                yield shape(TakGraphics.ShapeKind.RECTANGLE, middle(corners), List.of(corners), List.of(), stroke, fill);
            }
            case CIRCLE -> pts.size() < 2 ? null : shape(TakGraphics.ShapeKind.CIRCLE, first, List.of(),
                List.of(new TakGraphics.Ring(meters(first, pts.get(1)), meters(first, pts.get(1)), 0)), stroke, fill);
            case RANGE_RING, BULLSEYE -> pts.size() < 2 ? null : shape(TakGraphics.ShapeKind.RANGE_BEARING_CIRCLE, first,
                List.of(), List.of(new TakGraphics.Ring(meters(first, pts.get(1)), meters(first, pts.get(1)), 0)),
                stroke, null);
            case ELLIPSE -> {
                if (pts.size() < 2) {
                    yield null;
                }
                Geodesy.Inverse along = Geodesy.inverse(first, pts.get(1));
                double across = pts.size() > 2 ? meters(first, pts.get(2)) : along.distanceMeters() / 2;
                yield shape(TakGraphics.ShapeKind.ELLIPSE, first, List.of(), List.of(new TakGraphics.Ring(
                    along.distanceMeters(), across, along.initialBearing())), stroke, fill);
            }
            // Arrow and Measure become range and bearing lines.
            case ARROW, MEASURE -> pts.size() < 2 ? null : shape(TakGraphics.ShapeKind.RANGE_BEARING_LINE, first,
                List.of(List.of(first, pts.get(pts.size() - 1))), List.of(), stroke, null);
            case LABEL -> null;
        };
        if (kind == Drawings.Kind.LABEL) {
            return Optional.of(CotBuilders.spot(uid, title, first.latitude(), first.longitude(), stroke, true, me, now));
        }
        Optional<CotEvent> event = Optional.ofNullable(shape).map(s -> CotBuilders.shape(uid, s, title, me, now));
        if (kind == Drawings.Kind.BULLSEYE) {
            event = event.map(e -> e.withDetail(e.detail().withChild(
                sa.core.cot.XmlElement.of(ItemGraphics.BULLSEYE_TAG, java.util.Map.of()))));
        }
        return event;
    }

    private static TakGraphics.Shape shape(TakGraphics.ShapeKind kind, GeoPoint center, List<List<GeoPoint>> lines,
                                           List<TakGraphics.Ring> rings, int stroke, Integer fill) {
        return new TakGraphics.Shape(kind, center, lines, rings, stroke, 3f, TakGraphics.StrokeStyle.SOLID, fill, false);
    }

    /** Center of the points' bounding box. */
    public static GeoPoint middle(List<GeoPoint> pts) {
        double minLat = 90;
        double maxLat = -90;
        double minLon = 180;
        double maxLon = -180;
        for (GeoPoint p : pts) {
            minLat = Math.min(minLat, p.latitude());
            maxLat = Math.max(maxLat, p.latitude());
            minLon = Math.min(minLon, p.longitude());
            maxLon = Math.max(maxLon, p.longitude());
        }
        return GeoPoint.of((minLat + maxLat) / 2, (minLon + maxLon) / 2);
    }

    private static double meters(GeoPoint a, GeoPoint b) {
        return Geodesy.inverse(a, b).distanceMeters();
    }
}
