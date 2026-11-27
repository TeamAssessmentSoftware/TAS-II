package sa.core.coord;

import sa.core.geo.GeoPoint;
import sa.core.geo.Wgs84;

/**
 * Universal Transverse Mercator on WGS84, using Krüger's series to third order in n
 * (millimetre accuracy inside a zone).
 */
public final class Utm {

    public record Coordinate(int zone, boolean north, double easting, double northing) {
        public Coordinate {
            if (zone < 1 || zone > 60) {
                throw new IllegalArgumentException("UTM zone out of range: " + zone);
            }
        }
    }

    static final double K0 = 0.9996;
    static final double FALSE_EASTING = 500_000.0;
    static final double FALSE_NORTHING_SOUTH = 10_000_000.0;

    private static final double N = Wgs84.F / (2 - Wgs84.F);
    private static final double BIG_A = Wgs84.A / (1 + N) * (1 + N * N / 4 + N * N * N * N / 64);
    private static final double[] ALPHA = {
        N / 2 - 2 * N * N / 3 + 5 * N * N * N / 16,
        13 * N * N / 48 - 3 * N * N * N / 5,
        61 * N * N * N / 240,
    };
    private static final double[] BETA = {
        N / 2 - 2 * N * N / 3 + 37 * N * N * N / 96,
        N * N / 48 + N * N * N / 15,
        17 * N * N * N / 480,
    };
    private static final double[] DELTA = {
        2 * N - 2 * N * N / 3 - 2 * N * N * N,
        7 * N * N / 3 - 8 * N * N * N / 5,
        56 * N * N * N / 15,
    };
    private static final double TWO_ROOT_N = 2 * Math.sqrt(N) / (1 + N);

    private Utm() {
    }

    /** True where UTM applies; outside it MGRS uses UPS. */
    public static boolean covers(double latitude) {
        return latitude >= -80.0 && latitude < 84.0;
    }

    /** Standard zone, including the Norway and Svalbard exceptions. */
    public static int zoneFor(double lat, double lon) {
        double lonN = GeoPoint.normalizeLongitude(lon);
        int zone = (int) Math.floor((lonN + 180.0) / 6.0) + 1;
        if (zone > 60) {
            zone = 60;
        }
        if (lat >= 56.0 && lat < 64.0 && lonN >= 3.0 && lonN < 12.0) {
            return 32;
        }
        if (lat >= 72.0 && lat < 84.0 && lonN >= 0.0 && lonN < 42.0) {
            if (lonN < 9.0) {
                return 31;
            } else if (lonN < 21.0) {
                return 33;
            } else if (lonN < 33.0) {
                return 35;
            }
            return 37;
        }
        return zone;
    }

    public static double centralMeridian(int zone) {
        return zone * 6.0 - 183.0;
    }

    public static Coordinate fromGeodetic(double lat, double lon) {
        return fromGeodetic(lat, lon, zoneFor(lat, lon));
    }

    /** Projects into a given zone, which may be a neighbouring one. */
    public static Coordinate fromGeodetic(double lat, double lon, int zone) {
        double phi = Math.toRadians(lat);
        double dLambda = Math.toRadians(GeoPoint.normalizeLongitude(lon - centralMeridian(zone)));
        double sinPhi = Math.sin(phi);
        double t = Math.sinh(atanh(sinPhi) - TWO_ROOT_N * atanh(TWO_ROOT_N * sinPhi));
        double xiP = Math.atan2(t, Math.cos(dLambda));
        double etaP = atanh(Math.sin(dLambda) / Math.sqrt(1 + t * t));
        double xi = xiP;
        double eta = etaP;
        for (int j = 1; j <= 3; j++) {
            xi += ALPHA[j - 1] * Math.sin(2 * j * xiP) * Math.cosh(2 * j * etaP);
            eta += ALPHA[j - 1] * Math.cos(2 * j * xiP) * Math.sinh(2 * j * etaP);
        }
        double easting = FALSE_EASTING + K0 * BIG_A * eta;
        double northing = K0 * BIG_A * xi;
        boolean north = lat >= 0;
        if (!north) {
            northing += FALSE_NORTHING_SOUTH;
        }
        return new Coordinate(zone, north, easting, northing);
    }

    public static GeoPoint toGeodetic(Coordinate c) {
        double xi = (c.north() ? c.northing() : c.northing() - FALSE_NORTHING_SOUTH) / (K0 * BIG_A);
        double eta = (c.easting() - FALSE_EASTING) / (K0 * BIG_A);
        double xiP = xi;
        double etaP = eta;
        for (int j = 1; j <= 3; j++) {
            xiP -= BETA[j - 1] * Math.sin(2 * j * xi) * Math.cosh(2 * j * eta);
            etaP -= BETA[j - 1] * Math.cos(2 * j * xi) * Math.sinh(2 * j * eta);
        }
        double chi = Math.asin(Math.sin(xiP) / Math.cosh(etaP));
        double phi = chi;
        for (int j = 1; j <= 3; j++) {
            phi += DELTA[j - 1] * Math.sin(2 * j * chi);
        }
        double lambda = Math.atan2(Math.sinh(etaP), Math.cos(xiP));
        return GeoPoint.of(Math.toDegrees(phi), centralMeridian(c.zone()) + Math.toDegrees(lambda));
    }

    private static double atanh(double x) {
        return 0.5 * Math.log((1 + x) / (1 - x));
    }
}
