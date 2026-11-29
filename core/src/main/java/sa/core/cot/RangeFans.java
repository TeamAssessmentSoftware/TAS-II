package sa.core.cot;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Range fans, which stay on our own map and in our project and are never sent. */
public final class RangeFans {

    public static final String TYPE = "u-r-b-fan";
    static final String DETAIL = "__rangefan";
    public static final int MAX_RINGS = 100;
    private static final double ARC_STEP_DEGREES = 2;

    private RangeFans() {
    }

    /** A fan's rings from min to max meters every interval, across sweep degrees centered on orientation. */
    public record Fan(double orientation, double sweep, double minMeters, double maxMeters, double intervalMeters,
                      boolean edges, boolean orientationLine, boolean rangeValues) {
        public Fan {
            if (!(sweep > 0 && sweep <= 360)) {
                throw new IllegalArgumentException("spread must be more than 0 and at most 360 degrees");
            }
            if (!(minMeters >= 0 && maxMeters > minMeters)) {
                throw new IllegalArgumentException("the maximum distance must be more than the minimum");
            }
            if (!(intervalMeters > 0) || (maxMeters - minMeters) / intervalMeters > MAX_RINGS) {
                throw new IllegalArgumentException("the interval must give at most " + MAX_RINGS + " rings");
            }
            orientation = Geodesy.normalizeBearing(orientation);
        }

        /** TAKX's starting fan, rings every 100 meters from 100 to 500 all the way around. */
        public static Fan defaults() {
            return new Fan(0, 360, 100, 500, 100, true, false, true);
        }

        /** A starting fan sized to the view, five rings out to about an eighth of the eye height. */
        public static Fan forView(double eyeHeightMeters) {
            if (!(eyeHeightMeters > 0) || !Double.isFinite(eyeHeightMeters)) {
                return defaults();
            }
            double max = roundUp(Math.max(5, eyeHeightMeters / 8));
            double interval = max / 5;
            return new Fan(0, 360, interval, max, interval, true, false, true);
        }

        // Rounds up to two significant figures, so 7,973 becomes 8,000 and 512 becomes 520.
        private static double roundUp(double v) {
            double step = Math.pow(10, Math.floor(Math.log10(v)) - 1);
            return Math.ceil(v / step - 1e-9) * step;
        }

        /** The ring distances, from the minimum up to and including the maximum. */
        public List<Double> ranges() {
            List<Double> out = new ArrayList<>();
            int steps = (int) Math.floor((maxMeters - minMeters) / intervalMeters + 1e-9);
            for (int i = 0; i <= steps; i++) {
                double r = minMeters + i * intervalMeters;
                if (r > 0) {
                    out.add(r);
                }
            }
            if (out.isEmpty() || out.get(out.size() - 1) < maxMeters - 1e-6) {
                out.add(maxMeters);
            }
            return out;
        }

        public boolean full() {
            return sweep >= 360;
        }
    }

    public static boolean isFan(CotEvent e) {
        return e != null && TYPE.equals(e.type());
    }

    /** Builds the event that holds a fan on our map. */
    public static CotEvent event(String uid, String title, GeoPoint center, Fan f, int argb, CotBuilders.Identity creator,
                                 Instant now) {
        List<XmlElement> d = new ArrayList<>();
        d.add(XmlElement.of("contact", ordered("callsign", title)));
        d.add(XmlElement.of(DETAIL, ordered("orientation", num(f.orientation()), "sweep", num(f.sweep()),
            "min", num(f.minMeters()), "max", num(f.maxMeters()), "interval", num(f.intervalMeters()),
            "edges", Boolean.toString(f.edges()), "orientationLine", Boolean.toString(f.orientationLine()),
            "rangeValues", Boolean.toString(f.rangeValues()))));
        d.add(XmlElement.of("strokeColor", ordered("value", Integer.toString(argb))));
        d.add(XmlElement.of("link", ordered("uid", creator.uid(), "production_time", CotXml.formatTime(now),
            "type", "a-f-G-U-C", "parent_callsign", creator.callsign(), "relation", "p-p")));
        d.add(XmlElement.of("archive", Map.of()));
        XmlElement detail = new XmlElement("detail", Map.of(), d, "");
        return new CotEvent(uid, TYPE, "h-e", now, now, now.plus(Duration.ofDays(365)), center.latitude(),
            center.longitude(), CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    /** Reads a fan's settings, or empty when the event is not a usable fan. */
    public static Optional<Fan> read(CotEvent e) {
        if (!isFan(e)) {
            return Optional.empty();
        }
        return e.detailChild(DETAIL).flatMap(x -> {
            try {
                return Optional.of(new Fan(dbl(x, "orientation"), dbl(x, "sweep"), dbl(x, "min"), dbl(x, "max"),
                    dbl(x, "interval"), !"false".equals(x.attr("edges")), "true".equals(x.attr("orientationLine")),
                    !"false".equals(x.attr("rangeValues"))));
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
        });
    }

    /** One arc or full circle per ring, each running clockwise across the sweep. */
    public static List<List<GeoPoint>> arcs(GeoPoint center, Fan f) {
        List<List<GeoPoint>> out = new ArrayList<>();
        double start = f.orientation() - f.sweep() / 2;
        int steps = Math.max(2, (int) Math.ceil(f.sweep() / ARC_STEP_DEGREES));
        for (double r : f.ranges()) {
            List<GeoPoint> arc = new ArrayList<>(steps + 1);
            for (int i = 0; i <= steps; i++) {
                arc.add(Geodesy.direct(center, start + f.sweep() * i / steps, r));
            }
            out.add(arc);
        }
        return out;
    }

    /** The two edge lines from the minimum to the maximum distance, or none for a full circle. */
    public static List<List<GeoPoint>> edges(GeoPoint center, Fan f) {
        if (f.full() || !f.edges()) {
            return List.of();
        }
        double inner = f.minMeters();
        List<List<GeoPoint>> out = new ArrayList<>();
        for (double bearing : new double[] {f.orientation() - f.sweep() / 2, f.orientation() + f.sweep() / 2}) {
            GeoPoint from = inner > 0 ? Geodesy.direct(center, bearing, inner) : center;
            out.add(List.of(from, Geodesy.direct(center, bearing, f.maxMeters())));
        }
        return out;
    }

    /** The line from the center out to the maximum distance along the orientation, when it is shown. */
    public static List<GeoPoint> orientationLine(GeoPoint center, Fan f) {
        return f.orientationLine() ? List.of(center, Geodesy.direct(center, f.orientation(), f.maxMeters())) : List.of();
    }

    /** Every line a fan draws. */
    public static List<List<GeoPoint>> lines(GeoPoint center, Fan f) {
        List<List<GeoPoint>> out = new ArrayList<>(arcs(center, f));
        out.addAll(edges(center, f));
        List<GeoPoint> line = orientationLine(center, f);
        if (!line.isEmpty()) {
            out.add(line);
        }
        return out;
    }

    private static double dbl(XmlElement x, String key) {
        String v = x.attr(key);
        if (v == null) {
            throw new IllegalArgumentException("missing " + key);
        }
        return Double.parseDouble(v);
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.3f", v);
    }

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
