package sa.core.cot;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Builds the messages we send: our SA beacon and markers we place. */
public final class CotBuilders {

    public static final Duration SA_STALE = Duration.ofMinutes(2);
    public static final Duration MARKER_STALE = Duration.ofDays(365);

    private CotBuilders() {
    }

    /** Who is sending, for the beacon's takv and contact details. */
    public record Identity(String uid, String callsign, String team, String role, String device, String os,
                           String appName, String appVersion) {
    }

    /**
     * Our position report. {@code manual} marks a hand-set position as such, so other clients do not
     * take it for a GPS fix.
     */
    public static CotEvent selfSa(Identity id, double lat, double lon, double hae, boolean manual, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        d.add(XmlElement.of("takv", ordered("device", id.device(), "platform", id.appName(), "os", id.os(),
            "version", id.appVersion())));
        d.add(XmlElement.of("contact", ordered("endpoint", "*:-1:stcp", "callsign", id.callsign())));
        d.add(XmlElement.of("uid", ordered("Droid", id.callsign())));
        String src = manual ? "USER" : "GPS";
        d.add(XmlElement.of("precisionlocation", ordered("geopointsrc", src, "altsrc", Double.isNaN(hae) ? "???" : src)));
        d.add(XmlElement.of("__group", ordered("name", id.team(), "role", id.role())));
        d.add(XmlElement.of("track", ordered("course", "0.0", "speed", "0.0")));
        XmlElement detail = new XmlElement("detail", Map.of(), d, "");
        return new CotEvent(id.uid(), "a-f-G-U-C", manual ? "h-e" : "m-g", now, now, now.plus(SA_STALE), lat, lon,
            Double.isNaN(hae) ? CotEvent.UNKNOWN : hae, manual ? CotEvent.UNKNOWN : 10.0, CotEvent.UNKNOWN,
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

    /** The emergency types ATAK, WinTAK and TAKX send, with their CoT types; names appear in the ALERT pane. */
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

    /** Emergency beacons use our uid plus "-9-1-1", so every client knows whose emergency it is. */
    public static String emergencyUid(String selfUid) {
        return selfUid + "-9-1-1";
    }

    /**
     * The emergency beacon the ALERT pane sends while armed: shown by other TAK clients as an alert
     * at our position, linked back to us. It is resent while armed, so it stales after 10 seconds.
     */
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

    /** Cancels our emergency on every client that showed it; sent when ALERT is disarmed. */
    public static CotEvent emergencyCancel(Identity id, double lat, double lon, Instant now) {
        XmlElement detail = new XmlElement("detail", Map.of(),
            List.of(new XmlElement("emergency", ordered("cancel", "true"), List.of(), id.callsign())), "");
        return new CotEvent(emergencyUid(id.uid()), "b-a-o-can", "h-g-i-g-o", now, now, now.plusSeconds(10), lat, lon,
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
    }

    /** Asks peers to drop an item we published. */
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
}
