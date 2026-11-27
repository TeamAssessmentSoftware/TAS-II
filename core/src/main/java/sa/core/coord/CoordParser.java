package sa.core.coord;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sa.core.geo.GeoPoint;

/**
 * Reads a position typed by a person: MGRS, UTM, or latitude and longitude in DD, DDM or DMS,
 * with hemisphere letters or signs.
 */
public final class CoordParser {

    private static final Pattern UTM_FORM = Pattern.compile(
        "^(\\d{1,2})\\s*([NS])\\s+(\\d+(?:\\.\\d+)?)\\s*(?:mE|E)?\\s+(\\d+(?:\\.\\d+)?)\\s*(?:mN|N)?$",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("[-+]?\\d+(?:\\.\\d+)?");

    private CoordParser() {
    }

    public static GeoPoint parse(String input) {
        String s = input.trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("empty position");
        }
        try {
            return Mgrs.parse(s);
        } catch (IllegalArgumentException ignored) {
            // not MGRS, try the next form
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

    // splits "47 30 N 122 15 W" or "47.5 -122.25" into the latitude and longitude parts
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
            // hemisphere written first, e.g. "N47 30 W122 15"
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
