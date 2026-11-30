package sa.core.geo;

import java.util.Locale;

/** Formats ranges, bearings, heights and speeds in the units the user picked. */
public final class Units {

    /** Range units for distances. */
    public enum Range { METRIC, IMPERIAL, NAUTICAL }

    /** Bearing units, degrees or NATO mils of 6400 to the circle. */
    public enum Bearing { DEGREES, MILS }

    /** The north bearings are measured from. */
    public enum North { TRUE, MAGNETIC, GRID }

    /** Units for heights and elevations. */
    public enum Altitude { METERS, FEET }

    /** Units for speeds. */
    public enum Speed { KMH, MPH, KNOTS, MPS }

    private static volatile Range range = Range.METRIC;
    private static volatile Bearing bearing = Bearing.DEGREES;
    private static volatile North north = North.TRUE;
    private static volatile Altitude altitude = Altitude.METERS;
    private static volatile Speed speed = Speed.KMH;

    private Units() {
    }

    public static void set(Range r, Bearing b) {
        range = r == null ? Range.METRIC : r;
        bearing = b == null ? Bearing.DEGREES : b;
    }

    /** Sets the north reference, height units and speed units. */
    public static void set(North n, Altitude a, Speed s) {
        north = n == null ? North.TRUE : n;
        altitude = a == null ? Altitude.METERS : a;
        speed = s == null ? Speed.KMH : s;
    }

    public static Range range() {
        return range;
    }

    public static Bearing bearing() {
        return bearing;
    }

    public static North north() {
        return north;
    }

    public static Altitude altitude() {
        return altitude;
    }

    public static Speed speed() {
        return speed;
    }

    /** A distance in meters written in the chosen range units. */
    public static String distance(double meters) {
        return switch (range) {
            case METRIC -> meters < 1000 ? String.format(Locale.ROOT, "%.0f m", meters)
                : String.format(Locale.ROOT, meters < 100_000 ? "%.2f km" : "%.0f km", meters / 1000);
            case NAUTICAL -> meters < 185.2 ? String.format(Locale.ROOT, "%.0f m", meters)
                : String.format(Locale.ROOT, meters < 18_520 ? "%.2f nm" : "%.0f nm", meters / 1852);
            case IMPERIAL -> meters < 160.9344 ? String.format(Locale.ROOT, "%.0f ft", meters * 3.28084)
                : String.format(Locale.ROOT, meters < 16_093.44 ? "%.2f mi" : "%.0f mi", meters / 1609.344);
        };
    }

    /** A height in meters written in the chosen altitude units. */
    public static String height(double meters) {
        return altitude == Altitude.FEET ? String.format(Locale.ROOT, "%.0f ft", meters * 3.28084)
            : String.format(Locale.ROOT, "%.0f m", meters);
    }

    /** A speed in meters per second written in the chosen speed units. */
    public static String speed(double metersPerSecond) {
        return switch (speed) {
            case KMH -> String.format(Locale.ROOT, "%.1f km/h", metersPerSecond * 3.6);
            case MPH -> String.format(Locale.ROOT, "%.1f mph", metersPerSecond * 2.2369363);
            case KNOTS -> String.format(Locale.ROOT, "%.1f kn", metersPerSecond * 1.9438445);
            case MPS -> String.format(Locale.ROOT, "%.1f m/s", metersPerSecond);
        };
    }

    /** A true bearing in degrees written in the chosen units, from true north. */
    public static String bearing(double degrees, boolean tenths) {
        return format(degrees, "T", tenths);
    }

    /** A true bearing taken at a place, written in the chosen units from the chosen north. */
    public static String bearing(double degrees, GeoPoint at, boolean tenths) {
        if (at == null || north == North.TRUE) {
            return format(degrees, "T", tenths);
        }
        if (north == North.MAGNETIC) {
            return format(degrees - MagneticModel.declination(at.latitude(), at.longitude()), "M", tenths);
        }
        return format(degrees - gridConvergence(at.latitude(), at.longitude()), "G", tenths);
    }

    /** The angle in degrees from true north to MGRS grid north, clockwise. */
    public static double gridConvergence(double latitude, double longitude) {
        if (latitude > 84) {
            return longitude;
        }
        if (latitude < -80) {
            return -longitude;
        }
        double zone = Math.floor((longitude + 180) / 6) + 1;
        if (latitude >= 56 && latitude < 64 && longitude >= 3 && longitude < 12) {
            zone = 32;
        } else if (latitude >= 72 && longitude >= 0 && longitude < 42) {
            zone = longitude < 9 ? 31 : longitude < 21 ? 33 : longitude < 33 ? 35 : 37;
        }
        double central = zone * 6 - 183;
        double dl = Math.toRadians(((longitude - central) % 360 + 540) % 360 - 180);
        return Math.toDegrees(Math.atan(Math.tan(dl) * Math.sin(Math.toRadians(latitude))));
    }

    private static String format(double degrees, String ref, boolean tenths) {
        double d = (degrees % 360 + 360) % 360;
        if (bearing == Bearing.MILS) {
            return String.format(Locale.ROOT, "%04.0f mils%s", d * 6400 / 360, "T".equals(ref) ? "" : " " + ref);
        }
        return String.format(Locale.ROOT, tenths ? "%.1f°%s" : "%03.0f°%s", d, ref);
    }
}
