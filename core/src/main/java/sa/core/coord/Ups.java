package sa.core.coord;

import sa.core.geo.GeoPoint;
import sa.core.geo.Wgs84;

/** Universal Polar Stereographic, used north of 84°N and south of 80°S. */
public final class Ups {

    public record Coordinate(boolean north, double easting, double northing) {
    }

    static final double K0 = 0.994;
    static final double FALSE_ORIGIN = 2_000_000.0;

    private static final double E = Wgs84.E;
    private static final double C = 2 * Wgs84.A * K0
        / Math.sqrt(Math.pow(1 + E, 1 + E) * Math.pow(1 - E, 1 - E));

    private Ups() {
    }

    public static Coordinate fromGeodetic(double lat, double lon) {
        boolean north = lat >= 0;
        double phi = Math.toRadians(Math.abs(lat));
        double lambda = Math.toRadians(lon);
        double sinPhi = Math.sin(phi);
        double t = Math.tan(Math.PI / 4 - phi / 2) / Math.pow((1 - E * sinPhi) / (1 + E * sinPhi), E / 2);
        double rho = C * t;
        double easting = FALSE_ORIGIN + rho * Math.sin(lambda);
        double northing = north ? FALSE_ORIGIN - rho * Math.cos(lambda) : FALSE_ORIGIN + rho * Math.cos(lambda);
        return new Coordinate(north, easting, northing);
    }

    public static GeoPoint toGeodetic(Coordinate c) {
        double dx = c.easting() - FALSE_ORIGIN;
        double dy = c.northing() - FALSE_ORIGIN;
        double rho = Math.hypot(dx, dy);
        double t = rho / C;
        // Conformal latitude first, then iterate to geodetic.
        double phi = Math.PI / 2 - 2 * Math.atan(t);
        for (int i = 0; i < 20; i++) {
            double sinPhi = Math.sin(phi);
            double next = Math.PI / 2 - 2 * Math.atan(t * Math.pow((1 - E * sinPhi) / (1 + E * sinPhi), E / 2));
            if (Math.abs(next - phi) < 1e-14) {
                phi = next;
                break;
            }
            phi = next;
        }
        double lambda = c.north() ? Math.atan2(dx, -dy) : Math.atan2(dx, dy);
        double lat = Math.toDegrees(phi);
        return GeoPoint.of(c.north() ? lat : -lat, rho == 0 ? 0 : Math.toDegrees(lambda));
    }
}
