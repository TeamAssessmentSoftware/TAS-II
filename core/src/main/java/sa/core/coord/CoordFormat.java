package sa.core.coord;

import java.util.Locale;
import sa.core.geo.GeoPoint;

/** The position formats offered in the status bar and the Go To dialog. */
public enum CoordFormat {
    MGRS("MGRS"),
    UTM("UTM"),
    DD("Decimal Degrees"),
    DMS("Degrees Minutes Seconds"),
    DDM("Degrees Decimal Minutes");

    private final String label;

    CoordFormat(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public CoordFormat next() {
        CoordFormat[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public String format(GeoPoint p) {
        return format(p.latitude(), p.longitude());
    }

    public String format(double lat, double lon) {
        return switch (this) {
            // TAKX joins zone, band and square (11TLG 42097 06452); the parser takes either form
            case MGRS -> Mgrs.format(lat, lon, 5).replaceFirst("^(\\d+[A-Z]) ", "$1");
            case UTM -> formatUtm(lat, lon);
            case DD -> String.format(Locale.ROOT, "%.5f° %s  %.5f° %s",
                Math.abs(lat), lat >= 0 ? "N" : "S", Math.abs(lon), lon >= 0 ? "E" : "W");
            case DMS -> dms(lat, true) + "  " + dms(lon, false);
            case DDM -> ddm(lat, true) + "  " + ddm(lon, false);
        };
    }

    private static String formatUtm(double lat, double lon) {
        if (!Utm.covers(lat)) {
            Ups.Coordinate u = Ups.fromGeodetic(lat, lon);
            return String.format(Locale.ROOT, "UPS %s %.0fmE %.0fmN", u.north() ? "N" : "S",
                Math.floor(u.easting()), Math.floor(u.northing()));
        }
        Utm.Coordinate u = Utm.fromGeodetic(lat, lon);
        return String.format(Locale.ROOT, "%d%s %.0fmE %.0fmN", u.zone(), u.north() ? "N" : "S",
            Math.floor(u.easting()), Math.floor(u.northing()));
    }

    static String dms(double value, boolean latitude) {
        String hemi = hemisphere(value, latitude);
        // work in tenths of a second so 59.96" rolls over instead of printing 60.0"
        long tenths = Math.round(Math.abs(value) * 36_000.0);
        long deg = tenths / 36_000;
        long min = (tenths % 36_000) / 600;
        double sec = (tenths % 600) / 10.0;
        return String.format(Locale.ROOT, latitude ? "%02d°%02d'%04.1f\"%s" : "%03d°%02d'%04.1f\"%s",
            deg, min, sec, hemi);
    }

    static String ddm(double value, boolean latitude) {
        String hemi = hemisphere(value, latitude);
        long thousandths = Math.round(Math.abs(value) * 60_000.0);
        long deg = thousandths / 60_000;
        double min = (thousandths % 60_000) / 1000.0;
        return String.format(Locale.ROOT, latitude ? "%02d°%06.3f'%s" : "%03d°%06.3f'%s", deg, min, hemi);
    }

    private static String hemisphere(double value, boolean latitude) {
        if (latitude) {
            return value >= 0 ? "N" : "S";
        }
        return value >= 0 ? "E" : "W";
    }
}
