package sa.core.geo;

import java.util.Locale;

/** Formats ranges and bearings in the units the user picked. */
public final class Units {

    /** Range units for distances. */
    public enum Range { METRIC, IMPERIAL, NAUTICAL }

    /** Bearing units, degrees or NATO mils of 6400 to the circle. */
    public enum Bearing { DEGREES, MILS }

    private static volatile Range range = Range.METRIC;
    private static volatile Bearing bearing = Bearing.DEGREES;

    private Units() {
    }

    public static void set(Range r, Bearing b) {
        range = r == null ? Range.METRIC : r;
        bearing = b == null ? Bearing.DEGREES : b;
    }

    public static Range range() {
        return range;
    }

    public static Bearing bearing() {
        return bearing;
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

    /** A true bearing in degrees written in the chosen bearing units. */
    public static String bearing(double degrees, boolean tenths) {
        double d = (degrees % 360 + 360) % 360;
        if (bearing == Bearing.MILS) {
            return String.format(Locale.ROOT, "%04.0f mils", d * 6400 / 360);
        }
        return String.format(Locale.ROOT, tenths ? "%.1f°T" : "%03.0f°T", d);
    }
}
