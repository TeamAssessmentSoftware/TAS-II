package sa.app.model;

import java.time.Instant;
import sa.core.cot.Affiliation;
import sa.core.cot.CotEvent;
import sa.core.geo.GeoPoint;

/**
 * Anything with a place on the map: a contact, a marker someone dropped, one of ours.
 * Immutable; the store replaces an item when it changes.
 */
public record MapItem(
    String uid,
    String title,
    String cotType,
    GeoPoint position,
    Kind kind,
    Origin origin,
    Instant updated,
    Instant stale,
    String remarks,
    CotEvent lastEvent) {

    public enum Kind { CONTACT, MARKER, SPOT }

    public enum Origin { MINE, MESH, SERVER }

    public Affiliation affiliation() {
        return Affiliation.of(cotType).orElse(Affiliation.UNKNOWN);
    }

    public boolean isStale(Instant now) {
        return stale != null && !now.isBefore(stale);
    }

    /** A TAK user is an atom that carries a contact endpoint. */
    public static Kind kindOf(CotEvent e) {
        boolean contact = e.detailChild("contact").map(c -> c.attr("endpoint") != null).orElse(false);
        if (contact && e.type().startsWith("a-")) {
            return Kind.CONTACT;
        }
        return e.type().startsWith("b-m-p") ? Kind.SPOT : Kind.MARKER;
    }

    public static MapItem from(CotEvent e, Origin origin) {
        String title = e.callsign().orElse(e.uid());
        String remarks = e.detailChild("remarks").map(r -> r.text()).orElse("");
        double hae = e.hasHeight() ? e.hae() : Double.NaN;
        return new MapItem(e.uid(), title, e.type(), new GeoPoint(e.lat(), e.lon(), hae), kindOf(e), origin,
            e.time(), e.stale(), remarks, e);
    }
}
