package sa.core.coord;

import java.util.Locale;

/** Global Area Reference System cell names for latitude and longitude. */
public final class Gars {

    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ";

    private Gars() {
    }

    /** Five-minute cell name such as 361HN37. */
    public static String format(double lat, double lon) {
        double la = Math.max(-90, Math.min(lat, 90 - 1e-9));
        double lo = sa.core.geo.GeoPoint.normalizeLongitude(lon);
        if (lo >= 180) {
            lo -= 360;
        }
        long x = (long) Math.floor((lo + 180) * 12);
        long y = (long) Math.floor((la + 90) * 12);
        int quadrant = (int) ((1 - (y / 3) % 2) * 2 + (x / 3) % 2 + 1);
        int key = (int) ((2 - y % 3) * 3 + x % 3 + 1);
        return cell30(la, lo) + quadrant + key;
    }

    /** Thirty-minute cell name such as 361HN. */
    public static String cell30(double lat, double lon) {
        int x = (int) Math.floor((lon + 180) * 2);
        int y = (int) Math.floor((lat + 90) * 2);
        x = Math.max(0, Math.min(x, 719));
        y = Math.max(0, Math.min(y, 359));
        return String.format(Locale.ROOT, "%03d%c%c", x + 1, LETTERS.charAt(y / 24), LETTERS.charAt(y % 24));
    }
}
