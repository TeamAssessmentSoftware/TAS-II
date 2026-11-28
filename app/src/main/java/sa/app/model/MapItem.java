package sa.app.model;

import java.time.Instant;
import java.util.Optional;
import sa.core.cot.Affiliation;
import sa.core.cot.CotEvent;
import sa.core.cot.TakGraphics;
import sa.core.cot.TakRoutes;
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
    CotEvent lastEvent,
    TakGraphics.Shape shapeOrNull,
    TakGraphics.PointStyle style) {

    public enum Kind { CONTACT, MARKER, SPOT }

    /** Where an item came from: made here, received over mesh or a TAK Server, or imported from a KML file. */
    public enum Origin { MINE, MESH, SERVER, FILE }

    /** The outline a drawing tool made, for shapes; points have none. */
    public Optional<TakGraphics.Shape> shape() {
        return Optional.ofNullable(shapeOrNull);
    }

    /** The same item at a new place, as Quick Move leaves it; the newest time makes it replace the old one. */
    public MapItem movedTo(GeoPoint p, Instant now) {
        CotEvent e = lastEvent;
        CotEvent moved = new CotEvent(e.uid(), e.type(), e.how(), now, now, e.stale().isAfter(now) ? e.stale() : now,
            p.latitude(), p.longitude(), p.hasHeight() ? p.heightHae() : CotEvent.UNKNOWN, e.ce(), e.le(), e.detail(),
            e.access(), e.qos(), e.opex());
        return from(moved, origin);
    }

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
        // parsed once here: freehand strokes are nested XML and would be too slow to read every frame
        TakGraphics.Shape shape = TakGraphics.shape(e).orElse(null);
        // freehand events carry no point of their own and ATAK sends routes at 0,0, so both sit where they start
        GeoPoint at = shape != null && (shape.kind() == TakGraphics.ShapeKind.FREEHAND || TakRoutes.isRoute(e))
            ? shape.centre() : new GeoPoint(e.lat(), e.lon(), hae);
        // imported file overlays stay until the user removes them
        Instant stale = origin == Origin.FILE ? null : e.stale();
        return new MapItem(e.uid(), title, e.type(), at, kindOf(e), origin, e.time(), stale, remarks, e, shape,
            TakGraphics.pointStyle(e));
    }
}
