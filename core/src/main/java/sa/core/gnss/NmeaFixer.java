package sa.core.gnss;

import java.util.Optional;

/** Builds fixes from a receiver's sentences, one for each sentence that carries a valid position. */
public final class NmeaFixer {

    private static final double KNOT = 1852.0 / 3600.0;
    // Typical range error of a single-frequency receiver, which scales HDOP into meters.
    private static final double UERE = 5.0;
    private static final String[] QUALITY = {"No fix", "GPS", "DGPS", "PPS", "RTK", "RTK float", "Estimated", "Manual",
        "Simulated"};

    private double altitudeMsl = Double.NaN;
    private double separation = Double.NaN;
    private double hdop = Double.NaN;
    private double course = Double.NaN;
    private double speed = Double.NaN;
    private double accuracy = Double.NaN;
    private int satellites = -1;
    private String quality = "GPS";
    private boolean fixed;

    /** Takes one sentence and returns a fix when it carried a valid position. */
    public Optional<GnssFix> accept(Nmea.Sentence sentence) {
        switch (sentence) {
            case Nmea.Gga g -> {
                fixed = g.quality() > 0 && !Double.isNaN(g.latitude()) && !Double.isNaN(g.longitude());
                satellites = g.satellites();
                if (!fixed) {
                    return Optional.empty();
                }
                altitudeMsl = g.altitudeMsl();
                separation = g.geoidSeparation();
                hdop = Double.isNaN(g.hdop()) ? hdop : g.hdop();
                int q = g.quality();
                quality = q > 0 && q < QUALITY.length ? QUALITY[q] : "GPS";
                return Optional.of(fix(g.latitude(), g.longitude()));
            }
            case Nmea.Rmc r -> {
                fixed = r.valid() && !Double.isNaN(r.latitude()) && !Double.isNaN(r.longitude());
                if (!fixed) {
                    return Optional.empty();
                }
                speed = Double.isNaN(r.speedKnots()) ? speed : r.speedKnots() * KNOT;
                course = r.course();
                return Optional.of(fix(r.latitude(), r.longitude()));
            }
            case Nmea.Gst t -> {
                if (!Double.isNaN(t.latitudeError()) && !Double.isNaN(t.longitudeError())) {
                    accuracy = Math.hypot(t.latitudeError(), t.longitudeError());
                }
                return Optional.empty();
            }
            case Nmea.Gsa a -> {
                hdop = Double.isNaN(a.hdop()) ? hdop : a.hdop();
                return Optional.empty();
            }
            case Nmea.Vtg v -> {
                course = v.course();
                speed = !Double.isNaN(v.speedKmh()) ? v.speedKmh() / 3.6 : v.speedKnots() * KNOT;
                return Optional.empty();
            }
        }
    }

    /** True while the last position sentence carried a valid fix. */
    public boolean fixed() {
        return fixed;
    }

    /** Satellites in use from the last GGA sentence, or -1 when unknown. */
    public int satellites() {
        return satellites;
    }

    private GnssFix fix(double lat, double lon) {
        double acc = !Double.isNaN(accuracy) ? accuracy : hdop * UERE;
        double hae = altitudeMsl + separation;
        return new GnssFix(lat, lon, altitudeMsl, hae, course, speed, acc, satellites, quality);
    }
}
