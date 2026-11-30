package sa.core.cot;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Builds the CoT messages we send. */
public final class CotBuilders {

    public static final Duration SA_STALE = Duration.ofMinutes(2);
    public static final Duration MARKER_STALE = Duration.ofDays(365);

    private CotBuilders() {
    }

    /** Sender details for the beacon. */
    public record Identity(String uid, String callsign, String team, String role, String device, String os,
                           String appName, String appVersion, String type, String email, String urn) {

        public static final String DEFAULT_TYPE = "a-f-G-U-C";

        public Identity {
            type = type == null || type.isBlank() ? DEFAULT_TYPE : type;
            email = email == null ? "" : email.strip();
            urn = urn == null ? "" : urn.strip();
        }

        public Identity(String uid, String callsign, String team, String role, String device, String os,
                        String appName, String appVersion) {
            this(uid, callsign, team, role, device, os, appName, appVersion, DEFAULT_TYPE, "", "");
        }
    }

    /** Our position report, marked manual when set by hand. */
    public static CotEvent selfSa(Identity id, double lat, double lon, double hae, boolean manual, Instant now) {
        return selfSa(id, "*:-1:stcp", lat, lon, hae, manual, now);
    }

    /** Our position report with our direct endpoint. */
    public static CotEvent selfSa(Identity id, String endpoint, double lat, double lon, double hae, boolean manual,
                                  Instant now) {
        return selfSa(id, endpoint, lat, lon, hae, manual, Double.NaN, Double.NaN, Double.NaN, now);
    }

    /** Our position report with the course in degrees, speed in meters per second and circular error in meters. */
    public static CotEvent selfSa(Identity id, String endpoint, double lat, double lon, double hae, boolean manual,
                                  double course, double speed, double ce, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        d.add(XmlElement.of("takv", ordered("device", id.device(), "platform", id.appName(), "os", id.os(),
            "version", id.appVersion())));
        Map<String, String> contact = ordered("endpoint", endpoint, "callsign", id.callsign());
        if (!id.email().isEmpty()) {
            contact.put("emailAddress", id.email());
        }
        d.add(XmlElement.of("contact", contact));
        if (!id.urn().isEmpty()) {
            d.add(XmlElement.of("vmf", ordered("urn", id.urn())));
        }
        d.add(XmlElement.of("uid", ordered("Droid", id.callsign())));
        String src = manual ? "USER" : "GPS";
        d.add(XmlElement.of("precisionlocation", ordered("geopointsrc", src, "altsrc", Double.isNaN(hae) ? "???" : src)));
        d.add(XmlElement.of("__group", ordered("name", id.team(), "role", id.role())));
        d.add(XmlElement.of("track", ordered("course", decimal(course), "speed", decimal(speed))));
        XmlElement detail = new XmlElement("detail", Map.of(), d, "");
        return new CotEvent(id.uid(), "a-f-G-U-C", manual ? "h-e" : "m-g", now, now, now.plus(SA_STALE), lat, lon,
            Double.isNaN(hae) ? CotEvent.UNKNOWN : hae, manual ? CotEvent.UNKNOWN : Double.isNaN(ce) ? 10.0 : ce,
            CotEvent.UNKNOWN,
            detail, null, null, null);
    }

    /** A point placed by hand, linked back to us as its creator. */
    public static CotEvent marker(String uid, String type, String title, double lat, double lon, String remarks,
                                  Identity creator, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        d.add(XmlElement.of("contact", ordered("callsign", title)));
        d.add(XmlElement.of("link", ordered("uid", creator.uid(), "production_time", CotXml.formatTime(now),
            "type", "a-f-G-U-C", "parent_callsign", creator.callsign(), "relation", "p-p")));
        d.add(XmlElement.of("archive", Map.of()));
        d.add(XmlElement.of("precisionlocation", ordered("altsrc", "???")));
        if (remarks != null && !remarks.isBlank()) {
            d.add(new XmlElement("remarks", Map.of(), List.of(), remarks));
        }
        XmlElement detail = new XmlElement("detail", Map.of(), d, "");
        return new CotEvent(uid, type, "h-g-i-g-o", now, now, now.plus(MARKER_STALE), lat, lon, CotEvent.UNKNOWN,
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    public static final Duration SHAPE_STALE = Duration.ofHours(24);

    /** Writes a drawn shape the way ATAK's drawing tools send it. */
    public static CotEvent shape(String uid, TakGraphics.Shape s, String title, Identity creator, Instant now) {
        String type = switch (s.kind()) {
            case POLYLINE, POLYGON -> "u-d-f";
            case RECTANGLE -> "u-d-r";
            case CIRCLE -> "u-d-c-c";
            case ELLIPSE -> "u-d-c-e";
            case FREEHAND -> "u-d-f-m";
            case RANGE_BEARING_LINE -> "u-rb-a";
            case RANGE_BEARING_CIRCLE -> "u-r-b-c-c";
            case RANGE_FAN -> throw new IllegalArgumentException("range fans are saved by RangeFans");
        };
        List<XmlElement> d = new ArrayList<>();
        GeoPoint at = s.center();
        switch (s.kind()) {
            case POLYLINE, RECTANGLE -> s.lines().get(0).forEach(p -> d.add(linkPoint(p)));
            case POLYGON -> {
                List<GeoPoint> ring = s.lines().get(0);
                ring.forEach(p -> d.add(linkPoint(p)));
                // Close the polygon by repeating its first vertex.
                if (!samePlace(ring.get(0), ring.get(ring.size() - 1))) {
                    d.add(linkPoint(ring.get(0)));
                }
            }
            case CIRCLE, ELLIPSE, RANGE_BEARING_CIRCLE -> d.add(shapeRings(uid, s));
            case FREEHAND -> {
                for (List<GeoPoint> stroke : s.lines()) {
                    d.add(XmlElement.of("link", ordered("line", CotXml.write(freehandStroke(stroke, s, title, now)))));
                }
            }
            case RANGE_BEARING_LINE -> {
                List<GeoPoint> l = s.lines().get(0);
                at = l.get(0);
                Geodesy.Inverse r = Geodesy.inverse(l.get(0), l.get(1));
                d.add(value("range", r.distanceMeters()));
                d.add(value("bearing", r.initialBearing()));
                d.add(value("inclination", 0));
                d.add(XmlElement.of("rangeUnits", ordered("value", "1")));
                d.add(XmlElement.of("bearingUnits", ordered("value", "0")));
                // True north reference.
                d.add(XmlElement.of("northRef", ordered("value", "0")));
            }
        }
        d.add(XmlElement.of("__shapeExtras", ordered("cpvis", "true", "editable", "true")));
        d.add(XmlElement.of("creator", ordered("uid", creator.uid(), "callsign", creator.callsign(),
            "time", CotXml.formatTime(now), "type", "a-f-G-U-C")));
        d.add(XmlElement.of("archive", Map.of()));
        d.add(XmlElement.of("labels_on", ordered("value", Boolean.toString(s.labelsOn()))));
        d.add(XmlElement.of("contact", ordered("callsign", title)));
        if (s.kind() == TakGraphics.ShapeKind.FREEHAND) {
            d.add(XmlElement.of("color", ordered("value", Integer.toString(s.strokeArgb()))));
        }
        d.add(XmlElement.of("strokeColor", ordered("value", Integer.toString(s.strokeArgb()))));
        d.add(XmlElement.of("strokeWeight", ordered("value", Float.toString(s.strokeWeight()))));
        d.add(XmlElement.of("strokeStyle", ordered("value", s.strokeStyle().name().toLowerCase(Locale.ROOT))));
        if (s.fillArgb() != null && s.closed()) {
            d.add(XmlElement.of("fillColor", ordered("value", Integer.toString(s.fillArgb()))));
        }
        d.add(XmlElement.of("remarks", Map.of()));
        XmlElement detail = new XmlElement("detail", Map.of(), d, "");
        return new CotEvent(uid, type, "h-e", now, now, now.plus(SHAPE_STALE), at.latitude(), at.longitude(),
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    /** Spot map point, as a colored dot or a text label. */
    public static CotEvent spot(String uid, String title, double lat, double lon, int argb, boolean textOnly,
                                Identity creator, Instant now) {
        return spot(uid, title, lat, lon, argb, textOnly, "", creator, now);
    }

    /** Spot map point with remarks. */
    public static CotEvent spot(String uid, String title, double lat, double lon, int argb, boolean textOnly,
                                String remarks, Identity creator, Instant now) {
        CotEvent base = marker(uid, "b-m-p-s-m", title, lat, lon, remarks, creator, now);
        List<XmlElement> d = new ArrayList<>(base.detail().children());
        d.add(XmlElement.of("usericon", ordered("iconsetpath",
            "COT_MAPPING_SPOTMAP/b-m-p-s-m/" + (textOnly ? "LABEL" : Integer.toString(argb)))));
        d.add(XmlElement.of("color", ordered("argb", Integer.toString(argb))));
        return base.withDetail(new XmlElement("detail", Map.of(), d, ""));
    }

    private static XmlElement linkPoint(GeoPoint p) {
        return XmlElement.of("link", ordered("point", p.latitude() + "," + p.longitude()));
    }

    private static XmlElement value(String name, double v) {
        return XmlElement.of(name, ordered("value", Double.toString(v)));
    }

    // Ring sizes for circles and ellipses, plus a KML style for exports.
    private static XmlElement shapeRings(String uid, TakGraphics.Shape s) {
        List<XmlElement> rings = new ArrayList<>();
        for (TakGraphics.Ring r : s.rings()) {
            if (s.kind() != TakGraphics.ShapeKind.ELLIPSE) {
                rings.add(XmlElement.of("ellipse", ordered("major", Double.toString(r.alongMeters()),
                    "minor", Double.toString(r.alongMeters()), "angle", "360")));
            } else if (r.acrossMeters() > r.alongMeters()) {
                rings.add(XmlElement.of("ellipse", ordered("major", Double.toString(2 * r.acrossMeters()),
                    "minor", Double.toString(2 * r.alongMeters()), "swapAxis", "true",
                    "angle", Double.toString(Geodesy.normalizeBearing(r.bearingDegrees() + 90)))));
            } else {
                rings.add(XmlElement.of("ellipse", ordered("major", Double.toString(2 * r.alongMeters()),
                    "minor", Double.toString(2 * r.acrossMeters()), "angle", Double.toString(r.bearingDegrees()))));
            }
        }
        XmlElement line = new XmlElement("LineStyle", Map.of(), List.of(
            new XmlElement("color", Map.of(), List.of(), kmlColor(s.strokeArgb())),
            new XmlElement("width", Map.of(), List.of(), Float.toString(s.strokeWeight()))), "");
        List<XmlElement> style = new ArrayList<>(List.of(line));
        if (s.fillArgb() != null) {
            style.add(new XmlElement("PolyStyle", Map.of(), List.of(
                new XmlElement("color", Map.of(), List.of(), kmlColor(s.fillArgb()))), ""));
        }
        rings.add(new XmlElement("link", ordered("uid", uid + ".Style", "type", "b-x-KmlStyle", "relation", "p-c"),
            List.of(new XmlElement("Style", Map.of(), style, "")), ""));
        return new XmlElement("shape", Map.of(), rings, "");
    }

    // KML colors are aabbggrr.
    private static String kmlColor(int argb) {
        return String.format(Locale.ROOT, "%02x%02x%02x%02x", (argb >>> 24) & 0xFF, argb & 0xFF,
            (argb >>> 8) & 0xFF, (argb >>> 16) & 0xFF);
    }

    // One freehand stroke as a nested u-d-f event.
    private static CotEvent freehandStroke(List<GeoPoint> pts, TakGraphics.Shape s, String title, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        pts.forEach(p -> d.add(linkPoint(p)));
        d.add(XmlElement.of("__shapeExtras", ordered("cpvis", "true", "editable", "true")));
        d.add(XmlElement.of("archive", Map.of()));
        d.add(XmlElement.of("labels_on", ordered("value", "false")));
        d.add(XmlElement.of("contact", ordered("callsign", title)));
        d.add(XmlElement.of("strokeColor", ordered("value", Integer.toString(s.strokeArgb()))));
        d.add(XmlElement.of("strokeWeight", ordered("value", Float.toString(s.strokeWeight()))));
        d.add(XmlElement.of("strokeStyle", ordered("value", s.strokeStyle().name().toLowerCase(Locale.ROOT))));
        GeoPoint c = pts.get(pts.size() / 2);
        return new CotEvent(java.util.UUID.randomUUID().toString(), "u-d-f", "h-e", now, now, now.plus(SHAPE_STALE),
            c.latitude(), c.longitude(), CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN,
            new XmlElement("detail", Map.of(), d, ""), null, null, null);
    }

    private static boolean samePlace(GeoPoint a, GeoPoint b) {
        return a.latitude() == b.latitude() && a.longitude() == b.longitude();
    }

    /** Emergency types with their CoT types. */
    public enum Emergency {
        ALERT_911("911 Alert", "b-a-o-tbl"),
        RING_THE_BELL("Ring The Bell", "b-a-o-pan"),
        GEOFENCE_BREACHED("Geo-fence Breached", "b-a-g"),
        IN_CONTACT("In Contact", "b-a-o-opn"),
        CUSTOM("Custom", "b-a-o-c");

        private final String label;
        private final String cotType;

        Emergency(String label, String cotType) {
            this.label = label;
            this.cotType = cotType;
        }

        public String label() {
            return label;
        }

        public String cotType() {
            return cotType;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** Uid of our emergency beacon. */
    public static String emergencyUid(String selfUid) {
        return selfUid + "-9-1-1";
    }

    /** Emergency beacon at our position, resent while armed. */
    public static CotEvent emergency(Identity id, Emergency type, String message, double lat, double lon, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        d.add(XmlElement.of("link", ordered("uid", id.uid(), "type", "a-f-G-U-C", "relation", "p-p")));
        d.add(XmlElement.of("contact", ordered("callsign", id.callsign() + "-Alert")));
        d.add(new XmlElement("emergency", ordered("type", type.label()), List.of(), id.callsign()));
        if (message != null && !message.isBlank()) {
            d.add(new XmlElement("remarks", Map.of(), List.of(), message));
        }
        return new CotEvent(emergencyUid(id.uid()), type.cotType(), "h-g-i-g-o", now, now, now.plusSeconds(10), lat,
            lon, CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN,
            new XmlElement("detail", Map.of(), d, ""), null, null, null);
    }

    /** Cancels our emergency on every client. */
    public static CotEvent emergencyCancel(Identity id, double lat, double lon, Instant now) {
        XmlElement detail = new XmlElement("detail", Map.of(),
            List.of(new XmlElement("emergency", ordered("cancel", "true"), List.of(), id.callsign())), "");
        return new CotEvent(emergencyUid(id.uid()), "b-a-o-can", "h-g-i-g-o", now, now, now.plusSeconds(10), lat, lon,
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    /** Asks peers to drop an item we published. */
    public static final String DIGITAL_POINTER = "b-m-p-s-p-i";

    /** The uid of one of our numbered digital pointers. */
    public static String digitalPointerUid(String selfUid, int index) {
        return selfUid + ".SPI" + index;
    }

    /** One of our numbered digital pointers, named and linked to us the way ATAK names its DP points. */
    public static CotEvent digitalPointer(Identity id, int index, double lat, double lon, Duration stale, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        d.add(XmlElement.of("contact", ordered("callsign", id.callsign() + ".DP" + index)));
        d.add(XmlElement.of("link", ordered("uid", id.uid(), "production_time", CotXml.formatTime(now),
            "type", "a-f-G-U-C", "parent_callsign", id.callsign(), "relation", "p-p")));
        d.add(XmlElement.of("precisionlocation", ordered("altsrc", "???")));
        XmlElement detail = new XmlElement("detail", Map.of(), d, "");
        return new CotEvent(digitalPointerUid(id.uid(), index), DIGITAL_POINTER, "h-e", now, now, now.plus(stale),
            lat, lon, CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    public static CotEvent delete(String uid, Instant now) {
        XmlElement detail = new XmlElement("detail", Map.of(),
            List.of(XmlElement.of("link", ordered("uid", uid, "relation", "none", "type", "none")),
                XmlElement.of("__forcedelete", Map.of())), "");
        return new CotEvent(uid, "t-x-d-d", "h-g-i-g-o", now, now, now.plusSeconds(20), 0, 0, CotEvent.UNKNOWN,
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) {
                m.put(kv[i], kv[i + 1]);
            }
        }
        return m;
    }

    private static String decimal(double v) {
        return Double.isNaN(v) ? "0.0" : String.format(java.util.Locale.ROOT, "%.1f", v);
    }
}
