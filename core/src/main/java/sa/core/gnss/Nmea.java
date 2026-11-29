package sa.core.gnss;

import java.time.LocalTime;
import java.util.Optional;

/** Parses the NMEA 0183 sentences a GNSS receiver sends about its fix. */
public final class Nmea {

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
        if (Character.digit(s.charAt(star + 1), 16) * 16 + Character.digit(s.charAt(star + 2), 16) != sum
            || Character.digit(s.charAt(star + 1), 16) < 0 || Character.digit(s.charAt(star + 2), 16) < 0) {
            return Optional.empty();
        }
        String[] f = s.substring(1, star).split(",", -1);
        if (f[0].length() != 5) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(switch (f[0].substring(2)) {
                case "GGA" -> f.length < 12 ? null : new Gga(time(f[1]), angle(f[2], f[3], "S"), angle(f[4], f[5], "W"),
                    integer(f[6], 0), integer(f[7], -1), number(f[8]), number(f[9]), number(f[11]));
                case "RMC" -> f.length < 10 ? null : new Rmc(time(f[1]), "A".equals(f[2]), angle(f[3], f[4], "S"),
                    angle(f[5], f[6], "W"), number(f[7]), number(f[8]));
                case "GST" -> f.length < 9 ? null : new Gst(time(f[1]), number(f[6]), number(f[7]), number(f[8]));
                case "GSA" -> f.length < 18 ? null : new Gsa(integer(f[2], 1), number(f[15]), number(f[16]), number(f[17]));
                case "VTG" -> f.length < 8 ? null : new Vtg(number(f[1]), number(f[5]), number(f[7]));
                default -> null;
            });
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    // Degrees and decimal minutes to signed decimal degrees.
    private static double angle(String value, String hemisphere, String negative) {
        if (value.isEmpty()) {
            return Double.NaN;
        }
        double v = Double.parseDouble(value);
        double degrees = Math.floor(v / 100);
        double d = degrees + (v - degrees * 100) / 60;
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

    private static double number(String value) {
        return value.isEmpty() ? Double.NaN : Double.parseDouble(value);
    }

    private static int integer(String value, int fallback) {
        return value.isEmpty() ? fallback : Integer.parseInt(value);
    }
}
