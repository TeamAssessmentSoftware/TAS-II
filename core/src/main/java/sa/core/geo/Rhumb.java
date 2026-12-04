package sa.core.geo;

/** Rhumb lines on the WGS 84 ellipsoid, the paths that keep one compass heading. */
public final class Rhumb {

    private static final double N = Wgs84.F / (2 - Wgs84.F);
    // Radius that turns rectifying latitude into distance along a meridian.
    private static final double RECT = Wgs84.A / (1 + N) * (1 + N * N / 4 + N * N * N * N / 64);

    private Rhumb() {
    }

    /** Point reached from start after meters along a constant heading in degrees true, or null past a pole. */
    public static GeoPoint direct(GeoPoint start, double headingDeg, double meters) {
        double alpha = Math.toRadians(headingDeg);
        double phi1 = Math.toRadians(start.latitude());
        double mu1 = rectifying(phi1);
        double mu2 = mu1 + meters * Math.cos(alpha) / RECT;
        if (Math.abs(mu2) > Math.PI / 2) {
            return null;
        }
        double phi2 = fromRectifying(mu2);
        // Both differences come from the same two latitudes, so small series errors cancel in their ratio.
        double dmu = rectifying(phi2) - mu1;
        // Change in isometric latitude per unit of rectifying latitude along the line.
        double q;
        if (Math.abs(dmu) > 1e-5) {
            q = (isometric(phi2) - isometric(phi1)) / dmu;
        } else {
            // Nearly east-west lines use the slope at the middle latitude, where the difference would lose digits.
            double s = Math.sin((phi1 + phi2) / 2);
            q = RECT * Math.sqrt(1 - Wgs84.E2 * s * s) / (Wgs84.A * Math.cos((phi1 + phi2) / 2));
        }
        double dlambda = meters * Math.sin(alpha) * q / RECT;
        return new GeoPoint(Math.toDegrees(phi2), start.longitude() + Math.toDegrees(dlambda), start.heightHae());
    }

    // Rectifying latitude, from the series in the third flattening.
    static double rectifying(double phi) {
        double n2 = N * N;
        double n3 = n2 * N;
        double n4 = n3 * N;
        return phi - (1.5 * N - 9.0 / 16 * n3) * Math.sin(2 * phi) + (15.0 / 16 * n2 - 15.0 / 32 * n4) * Math.sin(4 * phi)
            - 35.0 / 48 * n3 * Math.sin(6 * phi) + 315.0 / 512 * n4 * Math.sin(8 * phi);
    }

    // Geodetic latitude for a rectifying latitude, from the inverse series.
    static double fromRectifying(double mu) {
        double n2 = N * N;
        double n3 = n2 * N;
        double n4 = n3 * N;
        return mu + (1.5 * N - 27.0 / 32 * n3) * Math.sin(2 * mu) + (21.0 / 16 * n2 - 55.0 / 32 * n4) * Math.sin(4 * mu)
            + 151.0 / 96 * n3 * Math.sin(6 * mu) + 1097.0 / 512 * n4 * Math.sin(8 * mu);
    }

    // Isometric latitude, which grows evenly along a rhumb line.
    static double isometric(double phi) {
        double s = Math.sin(phi);
        return asinh(Math.tan(phi)) - Wgs84.E * atanh(Wgs84.E * s);
    }

    private static double asinh(double x) {
        return Math.log(x + Math.sqrt(x * x + 1));
    }

    private static double atanh(double x) {
        return 0.5 * Math.log((1 + x) / (1 - x));
    }
}
