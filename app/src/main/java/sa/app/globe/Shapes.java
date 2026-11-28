package sa.app.globe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import sa.app.model.Drawings;
import sa.core.geo.Geodesy;
import sa.core.geo.GeoPoint;

/** Turns a drawing's defining points into the outline drawn on the globe, along true geodesics. */
public final class Shapes {

    private static final int CIRCLE_STEPS = 96;
    // a segment longer than this gets intermediate points so it follows the curve of the earth
    private static final double SEGMENT_METRES = 20_000;

    private Shapes() {
    }

    static List<GeoPoint> outline(Drawings.Kind kind, List<GeoPoint> pts) {
        return switch (kind) {
            case CIRCLE, RANGE_RING -> pts.size() < 2 ? pts : circle(pts.get(0), dist(pts.get(0), pts.get(1)));
            case ELLIPSE -> ellipse(pts);
            case RECTANGLE -> pts.size() < 2 ? pts : densify(box(pts.get(0), pts.get(1), false), true);
            case SQUARE -> pts.size() < 2 ? pts : densify(box(pts.get(0), pts.get(1), true), true);
            case POLYGON -> densify(pts, pts.size() > 2);
            case LABEL -> List.of();
            default -> densify(pts, false);
        };
    }

    /** The text drawn with a shape: measurements for measure lines, the title for the rest. */
    static String label(Drawings.Kind kind, List<GeoPoint> pts, String title) {
        if ((kind == Drawings.Kind.MEASURE || kind == Drawings.Kind.ARROW) && pts.size() >= 2) {
            Geodesy.Inverse r = Geodesy.inverse(pts.get(0), pts.get(pts.size() - 1));
            return distance(r.distanceMetres()) + "  " + String.format(Locale.ROOT, "%.1f°T", r.initialBearing());
        }
        if ((kind == Drawings.Kind.CIRCLE || kind == Drawings.Kind.RANGE_RING) && pts.size() >= 2) {
            String r = distance(dist(pts.get(0), pts.get(1)));
            return title == null ? r : title + "  " + r;
        }
        return title;
    }

    static GeoPoint labelAnchor(Drawings.Kind kind, List<GeoPoint> pts) {
        if (kind == Drawings.Kind.MEASURE && pts.size() >= 2) {
            Geodesy.Inverse r = Geodesy.inverse(pts.get(0), pts.get(1));
            return Geodesy.direct(pts.get(0), r.initialBearing(), r.distanceMetres() / 2);
        }
        return pts.get(0);
    }

    /** Distances as the measure tools and the Routes list show them. */
    public static String distance(double m) {
        if (m < 1000) {
            return String.format(Locale.ROOT, "%.0f m", m);
        }
        return String.format(Locale.ROOT, m < 100_000 ? "%.2f km" : "%.0f km", m / 1000);
    }

    private static double dist(GeoPoint a, GeoPoint b) {
        return Geodesy.inverse(a, b).distanceMetres();
    }

    private static List<GeoPoint> circle(GeoPoint centre, double radius) {
        List<GeoPoint> out = new ArrayList<>(CIRCLE_STEPS + 1);
        for (int i = 0; i <= CIRCLE_STEPS; i++) {
            out.add(Geodesy.direct(centre, 360.0 * i / CIRCLE_STEPS, radius));
        }
        return out;
    }

    // centre, then a point fixing one radius and a point fixing the other
    private static List<GeoPoint> ellipse(List<GeoPoint> pts) {
        if (pts.size() < 2) {
            return pts;
        }
        GeoPoint c = pts.get(0);
        Geodesy.Inverse major = Geodesy.inverse(c, pts.get(1));
        double a = major.distanceMetres();
        double b = pts.size() > 2 ? dist(c, pts.get(2)) : a / 2;
        double rot = Math.toRadians(major.initialBearing());
        List<GeoPoint> out = new ArrayList<>(CIRCLE_STEPS + 1);
        for (int i = 0; i <= CIRCLE_STEPS; i++) {
            double t = 2 * Math.PI * i / CIRCLE_STEPS;
            double x = a * Math.cos(t);
            double y = b * Math.sin(t);
            // rotate so the first radius points along the bearing the user dragged
            double east = x * Math.sin(rot) + y * Math.cos(rot);
            double north = x * Math.cos(rot) - y * Math.sin(rot);
            double bearing = Math.toDegrees(Math.atan2(east, north));
            out.add(Geodesy.direct(c, bearing, Math.hypot(east, north)));
        }
        return out;
    }

    static List<GeoPoint> box(GeoPoint a, GeoPoint b, boolean square) {
        double lat1 = a.latitude();
        double lon1 = a.longitude();
        double lat2 = b.latitude();
        double lon2 = b.longitude();
        if (square) {
            // equal sides in metres, keeping the corner the user started from
            double ns = dist(GeoPoint.of(lat1, lon1), GeoPoint.of(lat2, lon1));
            double ew = dist(GeoPoint.of(lat1, lon1), GeoPoint.of(lat1, lon2));
            double side = Math.max(ns, ew);
            GeoPoint n = Geodesy.direct(GeoPoint.of(lat1, lon1), lat2 >= lat1 ? 0 : 180, side);
            GeoPoint e = Geodesy.direct(GeoPoint.of(lat1, lon1), lon2 >= lon1 ? 90 : 270, side);
            lat2 = n.latitude();
            lon2 = e.longitude();
        }
        return List.of(GeoPoint.of(lat1, lon1), GeoPoint.of(lat1, lon2), GeoPoint.of(lat2, lon2), GeoPoint.of(lat2, lon1));
    }

    private static List<GeoPoint> densify(List<GeoPoint> pts, boolean close) {
        List<GeoPoint> out = new ArrayList<>();
        int n = pts.size();
        int segments = close ? n : n - 1;
        for (int i = 0; i < segments; i++) {
            GeoPoint a = pts.get(i);
            GeoPoint b = pts.get((i + 1) % n);
            Geodesy.Inverse r = Geodesy.inverse(a, b);
            int steps = Math.max(1, (int) Math.ceil(r.distanceMetres() / SEGMENT_METRES));
            for (int s = 0; s < steps; s++) {
                out.add(s == 0 ? a : Geodesy.direct(a, r.initialBearing(), r.distanceMetres() * s / steps));
            }
        }
        if (n > 0) {
            out.add(close ? pts.get(0) : pts.get(n - 1));
        }
        return out;
    }
}
