package sa.core.geo;

import java.util.List;

/** Moves a point for a distance, either on a constant heading or from point to point along a route. */
public final class Drift {

    /** Where the point ended up, its course there, the route point it heads for next, and whether it has stopped. */
    public record Step(GeoPoint at, double course, int next, boolean stopped) {
    }

    private Drift() {
    }

    /** Moves along a rhumb line, which keeps the same compass heading the whole way. */
    public static Step heading(GeoPoint from, double heading, double meters) {
        GeoPoint to = Rhumb.direct(from, heading, meters);
        return to == null ? new Step(from, heading, 0, true)
            : new Step(to, Geodesy.normalizeBearing(heading), 0, false);
    }

    /** Moves toward each route point in turn, starting with the given one, and stops on the last. */
    public static Step route(GeoPoint from, List<GeoPoint> points, int next, double meters) {
        GeoPoint at = from;
        double course = Double.NaN;
        double left = meters;
        int i = Math.max(0, next);
        while (i < points.size()) {
            GeoPoint target = points.get(i);
            double d = samePlace(at, target) ? 0 : Geodesy.inverse(at, target).distanceMeters();
            if (d <= left) {
                if (d > 0) {
                    course = Geodesy.inverse(at, target).initialBearing();
                }
                left -= d;
                at = target;
                i++;
            } else {
                course = Geodesy.inverse(at, target).initialBearing();
                at = Geodesy.direct(at, course, left);
                break;
            }
        }
        return new Step(at, course, Math.min(i, points.size()), i >= points.size());
    }

    private static boolean samePlace(GeoPoint a, GeoPoint b) {
        return a.latitude() == b.latitude() && a.longitude() == b.longitude();
    }
}
