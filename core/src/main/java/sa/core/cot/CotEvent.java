package sa.core.cot;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One Cursor on Target event. {@code detail} is the whole {@code <detail>} element, kept as received.
 * CoT uses 9999999 for an unknown height or error, so those values pass through unchanged.
 */
public record CotEvent(
    String uid,
    String type,
    String how,
    Instant time,
    Instant start,
    Instant stale,
    double lat,
    double lon,
    double hae,
    double ce,
    double le,
    XmlElement detail,
    String access,
    String qos,
    String opex) {

    public static final double UNKNOWN = 9_999_999.0;
    public static final String VERSION = "2.0";

    public CotEvent {
        if (uid == null || uid.isBlank()) {
            throw new IllegalArgumentException("CoT event needs a uid");
        }
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("CoT event needs a type");
        }
        if (time == null || start == null || stale == null) {
            throw new IllegalArgumentException("CoT event needs time, start and stale");
        }
        if (!(lat >= -90 && lat <= 90) || !(lon >= -180 && lon <= 180)) {
            throw new IllegalArgumentException("CoT point out of range: " + lat + ", " + lon);
        }
        if (how == null || how.isBlank()) {
            how = "h-g-i-g-o";
        }
        if (detail == null) {
            detail = new XmlElement("detail", Map.of(), List.of(), "");
        }
    }

    public boolean isStale(Instant now) {
        return !now.isBefore(stale);
    }

    public boolean hasHeight() {
        return hae != UNKNOWN && !Double.isNaN(hae);
    }

    /** Callsign from {@code <contact callsign>}, if present. */
    public Optional<String> callsign() {
        return detail.child("contact").map(c -> c.attr("callsign")).filter(s -> !s.isBlank());
    }

    public Optional<XmlElement> detailChild(String name) {
        return detail.child(name);
    }

    public CotEvent withDetail(XmlElement newDetail) {
        return new CotEvent(uid, type, how, time, start, stale, lat, lon, hae, ce, le, newDetail, access, qos, opex);
    }
}
