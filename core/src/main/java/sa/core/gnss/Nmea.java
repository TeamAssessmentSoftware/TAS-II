package sa.core.gnss;

import java.time.LocalTime;
import java.util.Optional;

/** Parses the NMEA 0183 sentences a GNSS receiver sends about its fix. */
public final class Nmea {

    // Limits beyond which a field is treated as unknown rather than trusted.
    private static final double DOP = 100;
    private static final double LOWEST = -1_000;
    private static final double HIGHEST = 100_000;
    private static final double GEOID = 200;
    private static final double KNOTS = 10_000;
    private static final double ERROR = 1_000_000;

    private Nmea() {
    }

    /** A sentence that carries part of a fix, with NaN for empty number fields. */
    public sealed interface Sentence permits Gga, Rmc, Gst, Gsa, Vtg {
    }

    /** Position, fix quality, satellites in use and altitude above mean sea level. */
    public record Gga(LocalTime time, double latitude, double longitude, int quality, int satellites, double hdop,
                      double altitudeMsl, double geoidSeparation) implements Sentence {
    }

    /** Position with its validity, speed over ground in knots and true course. */
    public record Rmc(LocalTime time, boolean valid, double latitude, double longitude, double speedKnots,
                      double course) implements Sentence {
    }

    /** Standard deviations of the position error in meters. */
    public record Gst(LocalTime time, double latitudeError, double longitudeError, double altitudeError)
        implements Sentence {
    }

    /** Fix type, where 1 is none, 2 is 2D and 3 is 3D, with the dilutions of precision. */
    public record Gsa(int fixType, double pdop, double hdop, double vdop) implements Sentence {
    }

    /** True course and speed over ground. */
    public record Vtg(double course, double speedKnots, double speedKmh) implements Sentence {
    }

    /** The sentence in a line, or empty when it is damaged or of a kind a fix does not use. */
    public static Optional<Sentence> parse(String line) {
        String s = line.strip();
        int star = s.lastIndexOf('*');
        if (!s.startsWith("$") || star < 0 || star + 3 != s.length()) {
            return Optional.empty();
        }
        int sum = 0;
        for (int i = 1; i < star; i++) {
            sum ^= s.charAt(i);
        }
        int hi = Character.digit(s.charAt(star + 1), 16);
        int lo = Character.digit(s.charAt(star + 2), 16);
        if (hi < 0 || lo < 0 || hi * 16 + lo != sum) {
            return Optional.empty();
        }
        String[] f = s.substring(1, star).split(",", -1);
        if (f[0].length() != 5) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(switch (f[0].substring(2)) {
                case "GGA" -> f.length < 12 ? null : new Gga(time(f[1]), angle(f[2], f[3], "S", 90),
                    angle(f[4], f[5], "W", 180), integer(f[6], 0, 0, 9), integer(f[7], -1, 0, 99), number(f[8], 0, DOP),
                    number(f[9], LOWEST, HIGHEST), number(f[11], -GEOID, GEOID));
                case "RMC" -> f.length < 10 ? null : new Rmc(time(f[1]), "A".equals(f[2]), angle(f[3], f[4], "S", 90),
                    angle(f[5], f[6], "W", 180), number(f[7], 0, KNOTS), number(f[8], 0, 360));
                case "GST" -> f.length < 9 ? null : new Gst(time(f[1]), number(f[6], 0, ERROR), number(f[7], 0, ERROR),
                    number(f[8], 0, ERROR));
                case "GSA" -> f.length < 18 ? null : new Gsa(integer(f[2], 1, 1, 3), number(f[15], 0, DOP),
                    number(f[16], 0, DOP), number(f[17], 0, DOP));
                case "VTG" -> f.length < 8 ? null : new Vtg(number(f[1], 0, 360), number(f[5], 0, KNOTS),
                    number(f[7], 0, KNOTS * 1.852));
                default -> null;
            });
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    // Degrees and decimal minutes to signed decimal degrees, or NaN for a value no receiver could send.
    private static double angle(String value, String hemisphere, String negative, double limit) {
        double v = number(value, 0, limit * 100 + 60);
        if (Double.isNaN(v)) {
            return Double.NaN;
        }
        double degrees = Math.floor(v / 100);
        double minutes = v - degrees * 100;
        double d = degrees + minutes / 60;
        if (minutes >= 60 || d > limit) {
            return Double.NaN;
        }
        return negative.equals(hemisphere) ? -d : d;
    }

    private static LocalTime time(String value) {
        if (value.length() < 6) {
            return null;
        }
        int nanos = 0;
        if (value.length() > 7 && value.charAt(6) == '.') {
            String frac = (value.substring(7) + "000000000").substring(0, 9);
            nanos = Integer.parseInt(frac);
        }
        return LocalTime.of(Integer.parseInt(value.substring(0, 2)), Integer.parseInt(value.substring(2, 4)),
            Integer.parseInt(value.substring(4, 6)), nanos);
    }

    // A number field, or NaN when it is empty, not finite or outside what a receiver can report.
    private static double number(String value, double min, double max) {
        if (value.isEmpty()) {
            return Double.NaN;
        }
        double v = Double.parseDouble(value);
        return v >= min && v <= max ? v : Double.NaN;
    }

    private static int integer(String value, int fallback, int min, int max) {
        if (value.isEmpty()) {
            return fallback;
        }
        int v = Integer.parseInt(value);
        return v >= min && v <= max ? v : fallback;
    }
}
