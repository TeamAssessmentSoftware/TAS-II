package sa.uas;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/** What the plugin knows about one vehicle, gathered from its telemetry. */
final class Vehicle {

    static final Duration STALE = Duration.ofSeconds(15);
    private static final DateTimeFormatter COT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        Locale.ROOT).withZone(java.time.ZoneOffset.UTC);
    // ArduPilot's copter flight modes by number.
    private static final Map<Long, String> COPTER_MODES = Map.ofEntries(Map.entry(0L, "Stabilize"),
        Map.entry(1L, "Acro"), Map.entry(2L, "Alt Hold"), Map.entry(3L, "Auto"), Map.entry(4L, "Guided"),
        Map.entry(5L, "Loiter"), Map.entry(6L, "RTL"), Map.entry(7L, "Circle"), Map.entry(9L, "Land"),
        Map.entry(16L, "PosHold"), Map.entry(17L, "Brake"), Map.entry(21L, "Smart RTL"));
    // ArduPilot's plane flight modes by number.
    private static final Map<Long, String> PLANE_MODES = Map.ofEntries(Map.entry(0L, "Manual"),
        Map.entry(1L, "Circle"), Map.entry(2L, "Stabilize"), Map.entry(5L, "FBWA"), Map.entry(6L, "FBWB"),
        Map.entry(10L, "Auto"), Map.entry(11L, "RTL"), Map.entry(12L, "Loiter"), Map.entry(15L, "Guided"),
        Map.entry(17L, "QStabilize"), Map.entry(18L, "QHover"), Map.entry(19L, "QLoiter"), Map.entry(21L, "QRTL"));

    final int system;
    String name;
    int type = -1;
    int autopilot = -1;
    boolean armed;
    long mode = -1;
    double lat = Double.NaN;
    double lon = Double.NaN;
    double altMsl = Double.NaN;
    double altHome = Double.NaN;
    // Height of the ellipsoid above sea level here, from the GPS, or NaN until a receiver reports it.
    double separation = Double.NaN;
    double heading = Double.NaN;
    double groundSpeed = Double.NaN;
    double climb = Double.NaN;
    int battery = -1;
    double volts = Double.NaN;
    int fixType = -1;
    int satellites = -1;
    Instant heard;

    Vehicle(int system) {
        this.system = system;
        this.name = "UAS " + system;
    }

    /** Takes in one telemetry message and says whether the vehicle's place or look on the map changed. */
    boolean apply(Mavlink.Message m, Instant now) {
        heard = now;
        switch (m) {
            case Mavlink.Heartbeat h -> {
                if (h.type() == 6) {
                    return false;
                }
                boolean changed = type != h.type() || armed != h.armed() || mode != h.customMode();
                type = h.type();
                autopilot = h.autopilot();
                armed = h.armed();
                mode = h.customMode();
                return changed;
            }
            case Mavlink.SysStatus s -> {
                battery = s.remainingPercent();
                volts = s.voltageMv() == 0xFFFF ? Double.NaN : s.voltageMv() / 1000.0;
                return false;
            }
            case Mavlink.GpsRaw g -> {
                fixType = g.fixType();
                satellites = g.satellites();
                if (g.altEllipsoidMm() != null) {
                    separation = (g.altEllipsoidMm() - g.altMm()) / 1000.0;
                }
                return false;
            }
            case Mavlink.Attitude _ -> {
                return false;
            }
            case Mavlink.GlobalPosition p -> {
                if (p.lat() == 0 && p.lon() == 0) {
                    return false;
                }
                lat = p.lat() / 1e7;
                lon = p.lon() / 1e7;
                altMsl = p.altMm() / 1000.0;
                altHome = p.relativeAltMm() / 1000.0;
                if (p.headingCdeg() != 0xFFFF) {
                    heading = p.headingCdeg() / 100.0;
                }
                groundSpeed = Math.hypot(p.vx(), p.vy()) / 100.0;
                climb = -p.vz() / 100.0;
                return true;
            }
            case Mavlink.VfrHud v -> {
                groundSpeed = v.groundspeed();
                climb = v.climb();
                return false;
            }
        }
    }

    boolean hasPosition() {
        return !Double.isNaN(lat);
    }

    boolean lost(Instant now) {
        return heard == null || Duration.between(heard, now).compareTo(STALE) > 0;
    }

    /** MIL-STD-2525 friendly air track for drones, with the rotary or fixed wing kind from the MAVLink type. */
    String cotType() {
        return switch (type) {
            case 2, 3, 4, 13, 14, 15, 29 -> "a-f-A-M-H-Q";
            case 1, 16, 19, 20, 21, 22, 23, 24, 25 -> "a-f-A-M-F-Q";
            case 10 -> "a-f-G-E-V";
            case 11 -> "a-f-S";
            case 12 -> "a-f-U";
            default -> "a-f-A-M-H-Q";
        };
    }

    String kind() {
        return switch (type) {
            case 1 -> "Fixed wing";
            case 2 -> "Quadcopter";
            case 3 -> "Coaxial";
            case 4 -> "Helicopter";
            case 13 -> "Hexacopter";
            case 14 -> "Octocopter";
            case 15 -> "Tricopter";
            case 10 -> "Rover";
            case 11 -> "Boat";
            case 12 -> "Submarine";
            case 19, 20, 21, 22, 23, 24, 25 -> "VTOL";
            default -> type < 0 ? "Unknown" : "Vehicle type " + type;
        };
    }

    String modeName() {
        if (mode < 0) {
            return "";
        }
        if (autopilot == 3) {
            String named = (type == 1 || (type >= 19 && type <= 25) ? PLANE_MODES : COPTER_MODES).get(mode);
            if (named != null) {
                return named;
            }
        }
        return "Mode " + mode;
    }

    /** The vehicle as a CoT event, linked to us as the station flying it, stale soon after the last report. */
    String toCot(String uid, String parentUid, String parentCallsign, Instant now) {
        String hae = Double.isNaN(separation) || Double.isNaN(altMsl) ? "9999999.0"
            : String.format(Locale.ROOT, "%.1f", altMsl + separation);
        StringBuilder remarks = new StringBuilder(kind());
        if (!modeName().isEmpty()) {
            remarks.append(", ").append(modeName());
        }
        remarks.append(armed ? ", armed" : ", disarmed");
        if (battery >= 0) {
            remarks.append(", battery ").append(battery).append('%');
        }
        if (!Double.isNaN(altHome)) {
            remarks.append(String.format(Locale.ROOT, ", %.0f m above home", altHome));
        }
        String time = COT_TIME.format(now);
        return "<event version=\"2.0\" uid=\"" + xml(uid) + "\" type=\"" + cotType() + "\" how=\"m-g\" time=\"" + time
            + "\" start=\"" + time + "\" stale=\"" + COT_TIME.format(now.plus(STALE)) + "\">"
            + String.format(Locale.ROOT, "<point lat=\"%.7f\" lon=\"%.7f\" hae=\"%s\" ce=\"9999999.0\" le=\"9999999.0\"/>",
                lat, lon, hae)
            + "<detail><contact callsign=\"" + xml(name) + "\"/>"
            + String.format(Locale.ROOT, "<track course=\"%.1f\" speed=\"%.2f\"/>",
                Double.isNaN(heading) ? 0 : heading, Double.isNaN(groundSpeed) ? 0 : groundSpeed)
            + "<link uid=\"" + xml(parentUid) + "\" type=\"a-f-G-U-C\""
            + (parentCallsign.isEmpty() ? "" : " parent_callsign=\"" + xml(parentCallsign) + "\"") + " relation=\"p-p\"/>"
            + "<precisionlocation geopointsrc=\"GPS\" altsrc=\"" + (hae.startsWith("9999999") ? "???" : "GPS") + "\"/>"
            + "<remarks>" + xml(remarks.toString()) + "</remarks></detail></event>";
    }

    private static String xml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
