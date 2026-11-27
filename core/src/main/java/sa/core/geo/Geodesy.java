package sa.core.geo;

/**
 * Ellipsoidal range and bearing on WGS84 using Vincenty's formulae.
 * Bearings are degrees true, clockwise from north, in [0, 360).
 */
public final class Geodesy {

    public record Inverse(double distanceMetres, double initialBearing, double finalBearing) {
    }

    private static final int MAX_ITERATIONS = 200;

    private Geodesy() {
    }

    public static Inverse inverse(GeoPoint from, GeoPoint to) {
        return inverse(from.latitude(), from.longitude(), to.latitude(), to.longitude());
    }

    public static Inverse inverse(double lat1Deg, double lon1Deg, double lat2Deg, double lon2Deg) {
        double a = Wgs84.A;
        double b = Wgs84.B;
        double f = Wgs84.F;
        double l = Math.toRadians(lon2Deg - lon1Deg);
        double u1 = Math.atan((1 - f) * Math.tan(Math.toRadians(lat1Deg)));
        double u2 = Math.atan((1 - f) * Math.tan(Math.toRadians(lat2Deg)));
        double sinU1 = Math.sin(u1);
        double cosU1 = Math.cos(u1);
        double sinU2 = Math.sin(u2);
        double cosU2 = Math.cos(u2);

        double lambda = l;
        double sinSigma = 0;
        double cosSigma = 0;
        double sigma = 0;
        double cosSqAlpha = 0;
        double cos2SigmaM = 0;
        double sinLambda = 0;
        double cosLambda = 0;
        boolean converged = false;
        for (int i = 0; i < MAX_ITERATIONS; i++) {
            sinLambda = Math.sin(lambda);
            cosLambda = Math.cos(lambda);
            double t1 = cosU2 * sinLambda;
            double t2 = cosU1 * sinU2 - sinU1 * cosU2 * cosLambda;
            sinSigma = Math.sqrt(t1 * t1 + t2 * t2);
            if (sinSigma == 0) {
                // same point
                return new Inverse(0, 0, 0);
            }
            cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda;
            sigma = Math.atan2(sinSigma, cosSigma);
            double sinAlpha = cosU1 * cosU2 * sinLambda / sinSigma;
            cosSqAlpha = 1 - sinAlpha * sinAlpha;
            // equatorial line: cosSqAlpha is zero
            cos2SigmaM = cosSqAlpha != 0 ? cosSigma - 2 * sinU1 * sinU2 / cosSqAlpha : 0;
            double c = f / 16 * cosSqAlpha * (4 + f * (4 - 3 * cosSqAlpha));
            double prev = lambda;
            lambda = l + (1 - c) * f * sinAlpha
                * (sigma + c * sinSigma * (cos2SigmaM + c * cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)));
            if (Math.abs(lambda - prev) < 1e-12) {
                converged = true;
                break;
            }
        }
        if (!converged) {
            // nearly antipodal: Vincenty does not converge, fall back to a sphere of mean radius
            return sphericalInverse(lat1Deg, lon1Deg, lat2Deg, lon2Deg);
        }

        double uSq = cosSqAlpha * (a * a - b * b) / (b * b);
        double bigA = 1 + uSq / 16384 * (4096 + uSq * (-768 + uSq * (320 - 175 * uSq)));
        double bigB = uSq / 1024 * (256 + uSq * (-128 + uSq * (74 - 47 * uSq)));
        double deltaSigma = bigB * sinSigma * (cos2SigmaM + bigB / 4 * (cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)
            - bigB / 6 * cos2SigmaM * (-3 + 4 * sinSigma * sinSigma) * (-3 + 4 * cos2SigmaM * cos2SigmaM)));
        double s = b * bigA * (sigma - deltaSigma);

        double fwd = Math.atan2(cosU2 * sinLambda, cosU1 * sinU2 - sinU1 * cosU2 * cosLambda);
        double rev = Math.atan2(cosU1 * sinLambda, -sinU1 * cosU2 + cosU1 * sinU2 * cosLambda);
        return new Inverse(s, normalizeBearing(Math.toDegrees(fwd)), normalizeBearing(Math.toDegrees(rev)));
    }

    /** Point reached from {@code start} after {@code distance} metres on {@code bearing} degrees true. */
    public static GeoPoint direct(GeoPoint start, double bearingDeg, double distance) {
        double a = Wgs84.A;
        double b = Wgs84.B;
        double f = Wgs84.F;
        double alpha1 = Math.toRadians(bearingDeg);
        double sinAlpha1 = Math.sin(alpha1);
        double cosAlpha1 = Math.cos(alpha1);
        double tanU1 = (1 - f) * Math.tan(Math.toRadians(start.latitude()));
        double cosU1 = 1 / Math.sqrt(1 + tanU1 * tanU1);
        double sinU1 = tanU1 * cosU1;
        double sigma1 = Math.atan2(tanU1, cosAlpha1);
        double sinAlpha = cosU1 * sinAlpha1;
        double cosSqAlpha = 1 - sinAlpha * sinAlpha;
        double uSq = cosSqAlpha * (a * a - b * b) / (b * b);
        double bigA = 1 + uSq / 16384 * (4096 + uSq * (-768 + uSq * (320 - 175 * uSq)));
        double bigB = uSq / 1024 * (256 + uSq * (-128 + uSq * (74 - 47 * uSq)));

        double sigma = distance / (b * bigA);
        double cos2SigmaM;
        double sinSigma;
        double cosSigma;
        int guard = 0;
        while (true) {
            cos2SigmaM = Math.cos(2 * sigma1 + sigma);
            sinSigma = Math.sin(sigma);
            cosSigma = Math.cos(sigma);
            double deltaSigma = bigB * sinSigma * (cos2SigmaM + bigB / 4 * (cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)
                - bigB / 6 * cos2SigmaM * (-3 + 4 * sinSigma * sinSigma) * (-3 + 4 * cos2SigmaM * cos2SigmaM)));
            double prev = sigma;
            sigma = distance / (b * bigA) + deltaSigma;
            if (Math.abs(sigma - prev) < 1e-12 || ++guard > MAX_ITERATIONS) {
                break;
            }
        }
        double tmp = sinU1 * sinSigma - cosU1 * cosSigma * cosAlpha1;
        double lat2 = Math.atan2(sinU1 * cosSigma + cosU1 * sinSigma * cosAlpha1,
            (1 - f) * Math.sqrt(sinAlpha * sinAlpha + tmp * tmp));
        double lambda = Math.atan2(sinSigma * sinAlpha1, cosU1 * cosSigma - sinU1 * sinSigma * cosAlpha1);
        double c = f / 16 * cosSqAlpha * (4 + f * (4 - 3 * cosSqAlpha));
        double l = lambda - (1 - c) * f * sinAlpha
            * (sigma + c * sinSigma * (cos2SigmaM + c * cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)));
        return new GeoPoint(Math.toDegrees(lat2), start.longitude() + Math.toDegrees(l), start.heightHae());
    }

    public static double normalizeBearing(double deg) {
        double r = deg % 360.0;
        return r < 0 ? r + 360.0 : r;
    }

    private static Inverse sphericalInverse(double lat1Deg, double lon1Deg, double lat2Deg, double lon2Deg) {
        double r = (2 * Wgs84.A + Wgs84.B) / 3;
        double p1 = Math.toRadians(lat1Deg);
        double p2 = Math.toRadians(lat2Deg);
        double dl = Math.toRadians(lon2Deg - lon1Deg);
        double h = Math.sin((p2 - p1) / 2) * Math.sin((p2 - p1) / 2)
            + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        double d = 2 * r * Math.asin(Math.min(1, Math.sqrt(h)));
        double fwd = Math.atan2(Math.sin(dl) * Math.cos(p2),
            Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl));
        double rev = Math.atan2(Math.sin(dl) * Math.cos(p1),
            -Math.cos(p2) * Math.sin(p1) + Math.sin(p2) * Math.cos(p1) * Math.cos(dl));
        return new Inverse(d, normalizeBearing(Math.toDegrees(fwd)), normalizeBearing(Math.toDegrees(rev)));
    }
}
