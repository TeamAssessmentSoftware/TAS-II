package sa.core.coord;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sa.core.geo.GeoPoint;

/**
 * Military Grid Reference System on WGS84, UTM between 80°S and 84°N and UPS beyond.
 * Grid values are truncated, never rounded, as the standard requires.
 */
public final class Mgrs {

    private static final String BANDS = "CDEFGHJKLMNPQRSTUVWX";
    private static final String[] UTM_COLUMNS = {"ABCDEFGH", "JKLMNPQR", "STUVWXYZ"};
    private static final String UTM_ROWS = "ABCDEFGHJKLMNPQRSTUV";

    // UPS letter sets by band A, B, Y, Z with their minimum easting / northing in 100 km units
    private static final String[] UPS_COLUMNS = {"JKLPQRSTUXYZ", "ABCFGHJKLPQR", "RSTUXYZ", "ABCFGHJ"};
    private static final int[] UPS_MIN_EASTING = {8, 20, 13, 20};
    private static final String UPS_ROWS_SOUTH = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String UPS_ROWS_NORTH = "ABCDEFGHJKLMNP";
    private static final int UPS_MIN_NORTHING_SOUTH = 8;
    private static final int UPS_MIN_NORTHING_NORTH = 13;

    private static final Pattern UTM_FORM = Pattern.compile(
        "^(\\d{1,2})\\s*([C-HJ-NP-X])\\s*([A-HJ-NP-Z])([A-HJ-NP-V])\\s*(\\d*)\\s*(\\d*)$");
    private static final Pattern UPS_FORM = Pattern.compile(
        "^([ABYZ])\\s*([A-HJ-NP-Z])([A-HJ-NP-Z])\\s*(\\d*)\\s*(\\d*)$");

    private Mgrs() {
    }

    public static String format(GeoPoint p) {
        return format(p.latitude(), p.longitude(), 5);
    }

    /** @param digits digits per axis, 0 to 5 (5 is one metre) */
    public static String format(double lat, double lon, int digits) {
        if (digits < 0 || digits > 5) {
            throw new IllegalArgumentException("digits must be 0..5: " + digits);
        }
        if (Utm.covers(lat)) {
            Utm.Coordinate u = Utm.fromGeodetic(lat, lon);
            int band = Math.min((int) Math.floor((lat + 80.0) / 8.0), BANDS.length() - 1);
            double e = clean(u.easting());
            double n = clean(u.northing());
            int col = (int) Math.floor(e / 100_000) - 1;
            int row = Math.floorMod((int) Math.floor(n / 100_000) + (u.zone() % 2 == 0 ? 5 : 0), 20);
            String square = "" + UTM_COLUMNS[(u.zone() - 1) % 3].charAt(col) + UTM_ROWS.charAt(row);
            return String.format(Locale.ROOT, "%d%c %s%s", u.zone(), BANDS.charAt(band), square,
                digitsPart(e, n, digits));
        }
        Ups.Coordinate u = Ups.fromGeodetic(lat, lon);
        int set = upsSet(u.north(), lon);
        double e = clean(u.easting());
        double n = clean(u.northing());
        char col = UPS_COLUMNS[set].charAt((int) Math.floor(e / 100_000) - UPS_MIN_EASTING[set]);
        String rows = u.north() ? UPS_ROWS_NORTH : UPS_ROWS_SOUTH;
        int minN = u.north() ? UPS_MIN_NORTHING_NORTH : UPS_MIN_NORTHING_SOUTH;
        char row = rows.charAt((int) Math.floor(n / 100_000) - minN);
        return String.format(Locale.ROOT, "%c %c%c%s", "ABYZ".charAt(set), col, row, digitsPart(e, n, digits));
    }

    /** Parses with or without spaces, any precision. Returns the centre of the grid square, as GEOTRANS does. */
    public static GeoPoint parse(String text) {
        String s = text.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        Matcher m = UTM_FORM.matcher(s);
        if (m.matches()) {
            return parseUtm(m);
        }
        m = UPS_FORM.matcher(s);
        if (m.matches()) {
            return parseUps(m);
        }
        throw new IllegalArgumentException("not an MGRS reference: " + text);
    }

    private static GeoPoint parseUtm(Matcher m) {
        int zone = Integer.parseInt(m.group(1));
        if (zone < 1 || zone > 60) {
            throw new IllegalArgumentException("MGRS zone out of range: " + zone);
        }
        char band = m.group(2).charAt(0);
        int colIdx = UTM_COLUMNS[(zone - 1) % 3].indexOf(m.group(3).charAt(0));
        if (colIdx < 0) {
            throw new IllegalArgumentException("column letter " + m.group(3) + " not used in zone " + zone);
        }
        double[] en = splitDigits(m.group(5), m.group(6));
        double easting = (colIdx + 1) * 100_000.0 + en[0];
        int rowIdx = Math.floorMod(UTM_ROWS.indexOf(m.group(4).charAt(0)) - (zone % 2 == 0 ? 5 : 0), 20);
        double northing = rowIdx * 100_000.0 + en[1];

        boolean north = band >= 'N';
        double bandLat = -80.0 + 8.0 * BANDS.indexOf(band);
        double minNorthing = Utm.fromGeodetic(bandLat, Utm.centralMeridian(zone), zone).northing() - 100_000;
        if (!north && bandLat == -80.0) {
            minNorthing = Math.max(0, minNorthing);
        }
        while (northing < minNorthing) {
            northing += 2_000_000.0;
        }
        return Utm.toGeodetic(new Utm.Coordinate(zone, north, easting, northing));
    }

    private static GeoPoint parseUps(Matcher m) {
        int set = "ABYZ".indexOf(m.group(1).charAt(0));
        boolean north = set >= 2;
        int colIdx = UPS_COLUMNS[set].indexOf(m.group(2).charAt(0));
        String rows = north ? UPS_ROWS_NORTH : UPS_ROWS_SOUTH;
        int rowIdx = rows.indexOf(m.group(3).charAt(0));
        if (colIdx < 0 || rowIdx < 0) {
            throw new IllegalArgumentException("grid square letters not valid in polar band " + m.group(1));
        }
        double[] en = splitDigits(m.group(4), m.group(5));
        double easting = (UPS_MIN_EASTING[set] + colIdx) * 100_000.0 + en[0];
        int minN = north ? UPS_MIN_NORTHING_NORTH : UPS_MIN_NORTHING_SOUTH;
        double northing = (minN + rowIdx) * 100_000.0 + en[1];
        return Ups.toGeodetic(new Ups.Coordinate(north, easting, northing));
    }

    private static double[] splitDigits(String a, String b) {
        String all = b.isEmpty() ? a : a + b;
        if (all.length() % 2 != 0 || all.length() > 10) {
            throw new IllegalArgumentException("MGRS needs an even number of digits, at most ten");
        }
        int half = all.length() / 2;
        double scale = Math.pow(10, 5 - half);
        if (half == 0) {
            return new double[] {scale / 2, scale / 2};
        }
        // middle of the square the digits name
        return new double[] {
            Integer.parseInt(all.substring(0, half)) * scale + scale / 2,
            Integer.parseInt(all.substring(half)) * scale + scale / 2,
        };
    }

    private static int upsSet(boolean north, double lon) {
        boolean west = lon < 0;
        if (north) {
            return west ? 2 : 3;
        }
        return west ? 0 : 1;
    }

    private static String digitsPart(double e, double n, int digits) {
        if (digits == 0) {
            return "";
        }
        int div = (int) Math.pow(10, 5 - digits);
        long ee = (long) Math.floor(e % 100_000) / div;
        long nn = (long) Math.floor(n % 100_000) / div;
        String fmt = " %0" + digits + "d %0" + digits + "d";
        return String.format(Locale.ROOT, fmt, ee, nn);
    }

    // stops 4306483.0 printing as ...482 after float noise
    private static double clean(double v) {
        return Math.floor(v * 1e6 + 0.5) / 1e6;
    }
}
