package sa.core.geo;

/**
 * A WGS84 position in degrees. Height is metres above the ellipsoid, or NaN when unknown.
 */
public record GeoPoint(double latitude, double longitude, double heightHae) {

    public GeoPoint {
        if (!(latitude >= -90.0 && latitude <= 90.0)) {
            throw new IllegalArgumentException("latitude out of range: " + latitude);
        }
        if (!Double.isFinite(longitude)) {
            throw new IllegalArgumentException("longitude not finite: " + longitude);
        }
        longitude = normalizeLongitude(longitude);
    }

    public static GeoPoint of(double latitude, double longitude) {
        return new GeoPoint(latitude, longitude, Double.NaN);
    }

    public boolean hasHeight() {
        return !Double.isNaN(heightHae);
    }

    public GeoPoint withHeight(double hae) {
        return new GeoPoint(latitude, longitude, hae);
    }

    /** Wraps into [-180, 180). */
    public static double normalizeLongitude(double lon) {
        if (lon >= -180.0 && lon < 180.0) {
            return lon;
        }
        double wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return wrapped == 180.0 ? -180.0 : wrapped;
    }
}
