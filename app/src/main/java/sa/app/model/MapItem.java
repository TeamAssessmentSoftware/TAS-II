package sa.app.model;

import java.time.Instant;
import java.util.Optional;
import sa.core.cot.Affiliation;
import sa.core.cot.CotEvent;
import sa.core.cot.TakGraphics;
import sa.core.cot.TakRoutes;
import sa.core.geo.GeoPoint;

/** Anything with a place on the map. */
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

    /** Where an item came from; PLUGIN items are live data a plugin puts on our map. */
    public enum Origin { MINE, MESH, SERVER, FILE, PLUGIN }

    /** The item's shape, empty for points. */
    public Optional<TakGraphics.Shape> shape() {
        return Optional.ofNullable(shapeOrNull);
    }

    /** Returns this item moved to a new place. */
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

    /** Works out what kind of item an event is. */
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
        // Parsed once, since reading shapes every frame is too slow.
        TakGraphics.Shape shape = TakGraphics.shape(e).orElse(null);
        // Freehand shapes and routes are placed at their first point.
        GeoPoint at = shape != null && (shape.kind() == TakGraphics.ShapeKind.FREEHAND || TakRoutes.isRoute(e))
            ? shape.center() : new GeoPoint(e.lat(), e.lon(), hae);
        // Imported items never go stale.
        Instant stale = origin == Origin.FILE ? null : e.stale();
        return new MapItem(e.uid(), title, e.type(), at, kindOf(e), origin, e.time(), stale, remarks, e, shape,
            TakGraphics.pointStyle(e));
    }
}
