package sa.core.coord;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sa.core.geo.GeoPoint;

/** Parses typed positions in MGRS, UTM, DD, DDM or DMS. */
public final class CoordParser {

    private static final Pattern UTM_FORM = Pattern.compile(
        "^(\\d{1,2})\\s*([NS])\\s+(\\d+(?:\\.\\d+)?)\\s*(?:mE|E)?\\s+(\\d+(?:\\.\\d+)?)\\s*(?:mN|N)?$",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("[-+]?\\d+(?:\\.\\d+)?");

    private CoordParser() {
    }

    /** The form a position is written in, or null when it does not parse. */
    public static CoordFormat formatOf(String input) {
        String s = input == null ? "" : input.trim();
        try {
            parse(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
        try {
            Mgrs.parse(s);
            return CoordFormat.MGRS;
        } catch (IllegalArgumentException ignored) {
            // Not MGRS.
        }
        if (UTM_FORM.matcher(s).matches()) {
            return CoordFormat.UTM;
        }
        Matcher m = NUMBER.matcher(s);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n >= 6 ? CoordFormat.DMS : n >= 4 ? CoordFormat.DDM : CoordFormat.DD;
    }

    /** The line shown under a location field naming the typed form and the position, or null when it does not parse. */
    public static String describe(String input) {
        CoordFormat f = formatOf(input);
        if (f == null) {
            return null;
        }
        GeoPoint p = parse(input);
        return String.format(java.util.Locale.ROOT, "%s : Lat %9.5f° Lon %9.5f°", f.label(), p.latitude(), p.longitude());
    }

    public static GeoPoint parse(String input) {
        String s = input.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("empty position");
        }
        try {
            return Mgrs.parse(s);
        } catch (IllegalArgumentException ignored) {
            // Not MGRS, so try the next form.
        }
        Matcher u = UTM_FORM.matcher(s);
        if (u.matches()) {
            int zone = Integer.parseInt(u.group(1));
            boolean north = u.group(2).equalsIgnoreCase("N");
            return Utm.toGeodetic(new Utm.Coordinate(zone, north,
                Double.parseDouble(u.group(3)), Double.parseDouble(u.group(4))));
        }
        return parseLatLon(s);
    }

    private static GeoPoint parseLatLon(String s) {
        String up = s.toUpperCase(Locale.ROOT).replace(',', ' ');
        List<String> halves = splitHalves(up);
        double lat = angle(halves.get(0), 'N', 'S');
        double lon = angle(halves.get(1), 'E', 'W');
        if (Math.abs(lat) > 90 || Math.abs(lon) > 180) {
            throw new IllegalArgumentException("position out of range: " + s);
        }
        return GeoPoint.of(lat, lon);
    }

    // Splits a position into latitude and longitude parts.
    private static List<String> splitHalves(String s) {
        int hemi = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 'N' || c == 'S') {
                hemi = i;
                break;
            }
        }
        if (hemi >= 0) {
            String first = s.substring(0, hemi + 1);
            String rest = s.substring(hemi + 1);
            // Hemisphere letter written first.
            if (first.replaceAll("[^0-9]", "").isEmpty()) {
                int next = indexOfAny(rest, "EW");
                if (next < 0) {
                    throw new IllegalArgumentException("missing E or W: " + s);
                }
                return List.of(first + rest.substring(0, next), rest.substring(next));
            }
            return List.of(first, rest);
        }
        List<String> nums = new ArrayList<>();
        Matcher m = NUMBER.matcher(s);
        while (m.find()) {
            nums.add(m.group());
        }
        if (nums.size() % 2 != 0 || nums.isEmpty() || nums.size() > 6) {
            throw new IllegalArgumentException("cannot read position: " + s);
        }
        int half = nums.size() / 2;
        String lonPart = String.join(" ", nums.subList(half, nums.size()));
        if (indexOfAny(s, "EW") >= 0 && !lonPart.startsWith("-")) {
            lonPart = lonPart + (s.contains("W") ? " W" : " E");
        }
        return List.of(String.join(" ", nums.subList(0, half)), lonPart);
    }

    private static double angle(String part, char pos, char neg) {
        double sign = 1;
        if (part.indexOf(neg) >= 0) {
            sign = -1;
        }
        List<Double> parts = new ArrayList<>();
        Matcher m = NUMBER.matcher(part);
        while (m.find()) {
            parts.add(Double.parseDouble(m.group()));
        }
        if (parts.isEmpty() || parts.size() > 3) {
            throw new IllegalArgumentException("cannot read angle: " + part);
        }
        double deg = parts.get(0);
        if (deg < 0) {
            sign = -sign;
            deg = -deg;
        }
        double value = deg;
        if (parts.size() > 1) {
            value += Math.abs(parts.get(1)) / 60.0;
        }
        if (parts.size() > 2) {
            value += Math.abs(parts.get(2)) / 3600.0;
        }
        if (part.indexOf(pos) >= 0 && sign < 0 && part.indexOf(neg) < 0) {
            throw new IllegalArgumentException("conflicting sign and hemisphere: " + part);
        }
        return sign * value;
    }

    private static int indexOfAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }
}
