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
}
