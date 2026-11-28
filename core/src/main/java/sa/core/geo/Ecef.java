package sa.core.geo;

/** ECEF conversions on WGS84, in metres. */
public final class Ecef {

    private Ecef() {
    }

    public static double[] fromGeodetic(double latDeg, double lonDeg, double hae) {
        double lat = Math.toRadians(latDeg);
        double lon = Math.toRadians(lonDeg);
        double sinLat = Math.sin(lat);
        double cosLat = Math.cos(lat);
        double n = Wgs84.A / Math.sqrt(1.0 - Wgs84.E2 * sinLat * sinLat);
        return new double[] {
            (n + hae) * cosLat * Math.cos(lon),
            (n + hae) * cosLat * Math.sin(lon),
            (n * (1.0 - Wgs84.E2) + hae) * sinLat,
        };
    }

    public static double[] fromGeodetic(GeoPoint p) {
        return fromGeodetic(p.latitude(), p.longitude(), p.hasHeight() ? p.heightHae() : 0.0);
    }

    /** Converts ECEF to geodetic by Newton iteration on latitude. */
    public static GeoPoint toGeodetic(double x, double y, double z) {
        double lon = Math.atan2(y, x);
        double p = Math.hypot(x, y);
        if (p < 1e-9) {
            // On the polar axis.
            double lat = z >= 0 ? 90.0 : -90.0;
            return new GeoPoint(lat, 0.0, Math.abs(z) - Wgs84.B);
        }
        double lat = Math.atan2(z, p * (1.0 - Wgs84.E2));
        for (int i = 0; i < 10; i++) {
            double sinLat = Math.sin(lat);
            double n = Wgs84.A / Math.sqrt(1.0 - Wgs84.E2 * sinLat * sinLat);
            double next = Math.atan2(z + Wgs84.E2 * n * sinLat, p);
            if (Math.abs(next - lat) < 1e-15) {
                lat = next;
                break;
            }
            lat = next;
        }
        // This height formula stays accurate near the poles.
        double sinLat = Math.sin(lat);
        double h = p * Math.cos(lat) + z * sinLat - Wgs84.A * Math.sqrt(1.0 - Wgs84.E2 * sinLat * sinLat);
        return new GeoPoint(Math.toDegrees(lat), Math.toDegrees(lon), h);
    }

    public static GeoPoint toGeodetic(double[] v) {
        return toGeodetic(v[0], v[1], v[2]);
    }

    /** Outward ellipsoid normal at a geodetic position, unit length. */
    public static double[] surfaceNormal(double latDeg, double lonDeg) {
        double lat = Math.toRadians(latDeg);
        double lon = Math.toRadians(lonDeg);
        return new double[] {Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)};
    }
}
