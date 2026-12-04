package sa.core.gnss;

import java.util.ArrayList;
import java.util.List;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

/** Turns a recorded NMEA log into a track. */
public final class NmeaLog {

    private NmeaLog() {
    }

    /** The log's valid positions as one line, or one point when it has a single position. */
    public static List<Kml.Feature> read(String text, String name) {
        NmeaFixer fixer = new NmeaFixer();
        List<GeoPoint> points = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            Nmea.parse(line).flatMap(fixer::accept).ifPresent(f -> {
                GeoPoint p = new GeoPoint(f.latitude(), f.longitude(), f.heightHae());
                GeoPoint last = points.isEmpty() ? null : points.get(points.size() - 1);
                if (last == null || last.latitude() != p.latitude() || last.longitude() != p.longitude()) {
                    points.add(p);
                }
            });
        }
        if (points.isEmpty()) {
            return List.of();
        }
        Kml.Geometry g = points.size() == 1 ? Kml.Geometry.POINT : Kml.Geometry.LINE;
        return List.of(new Kml.Feature(name, null, null, g, points, Kml.Style.NONE));
    }

    /** One recorded position and when it was taken. */
    public record Sample(java.time.Instant time, GeoPoint point) {
    }

    /** Writes a track as RMC and GGA sentences, with speed and course worked out between samples. */
    public static String write(List<Sample> samples) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < samples.size(); i++) {
            Sample s = samples.get(i);
            Sample prev = i > 0 ? samples.get(i - 1) : null;
            double knots = 0;
            double course = 0;
            if (prev != null) {
                sa.core.geo.Geodesy.Inverse r = sa.core.geo.Geodesy.inverse(prev.point(), s.point());
                double seconds = java.time.Duration.between(prev.time(), s.time()).toMillis() / 1000.0;
                knots = seconds > 0 ? r.distanceMeters() / seconds * 3600 / 1852 : 0;
                course = r.distanceMeters() > 0 ? r.initialBearing() : 0;
            }
            java.time.ZonedDateTime t = s.time().atZone(java.time.ZoneOffset.UTC);
            String hms = String.format(java.util.Locale.ROOT, "%02d%02d%06.3f", t.getHour(), t.getMinute(),
                t.getSecond() + t.getNano() / 1e9);
            String date = String.format(java.util.Locale.ROOT, "%02d%02d%02d", t.getDayOfMonth(), t.getMonthValue(),
                t.getYear() % 100);
            String lat = angle(Math.abs(s.point().latitude()), 2) + (s.point().latitude() < 0 ? ",S" : ",N");
            String lon = angle(Math.abs(s.point().longitude()), 3) + (s.point().longitude() < 0 ? ",W" : ",E");
            out.append(sentence(String.format(java.util.Locale.ROOT, "GPRMC,%s,A,%s,%s,%.2f,%.1f,%s,,,A", hms, lat, lon,
                knots, course, date))).append("\r\n");
            String alt = s.point().hasHeight() ? String.format(java.util.Locale.ROOT, "%.1f,M,0.0,M",
                s.point().heightHae()) : ",M,,M";
            out.append(sentence(String.format(java.util.Locale.ROOT, "GPGGA,%s,%s,%s,1,08,1.0,%s,,", hms, lat, lon, alt)))
                .append("\r\n");
        }
        return out.toString();
    }

    // Degrees as NMEA degrees and decimal minutes with the given number of degree digits.
    private static String angle(double degrees, int digits) {
        int whole = (int) degrees;
        double minutes = (degrees - whole) * 60;
        if (minutes >= 59.9999995) {
            whole++;
            minutes = 0;
        }
        return String.format(java.util.Locale.ROOT, "%0" + digits + "d%09.6f", whole, minutes);
    }

    // Wraps a sentence body with its dollar sign and checksum.
    private static String sentence(String body) {
        int sum = 0;
        for (int i = 0; i < body.length(); i++) {
            sum ^= body.charAt(i);
        }
        return "$" + body + String.format(java.util.Locale.ROOT, "*%02X", sum);
    }
}
