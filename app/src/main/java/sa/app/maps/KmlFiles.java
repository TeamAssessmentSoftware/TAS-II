package sa.app.maps;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import sa.app.globe.DrawnShapes;
import sa.app.model.MapItem;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.TakGraphics;
import sa.core.cot.XmlElement;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;
import sa.core.kml.Kml;

/**
 * Converts between KML features and map items for Maps ▸ KML/KMZ Import and Export, the Data tab's KML
 * buttons and files dropped on a globe. Placemarks become spots, lines and polygons under File Overlays;
 * export writes markers, spots and shapes back out with their colours.
 */
public final class KmlFiles {

    // KML's default colour for icons, lines and fills when a style says nothing
    private static final int KML_WHITE = 0xFFFFFFFF;
    // points per circle or ellipse when exported, since KML has no curves
    private static final int RING_POINTS = 72;
    private static final Pattern BREAK = Pattern.compile("(?i)<br\\s*/?>|</p>|</div>|</tr>|</li>|</h[1-6]>");
    private static final Pattern TAG = Pattern.compile("(?s)<!--.*?-->|<[^>]*>");

    private KmlFiles() {
    }

    /**
     * The map items for one imported file. Their uids start with {@code kml-<overlayId>-} so they never collide
     * with CoT from the network, and their origin is FILE, so nothing sends or sweeps them on its own.
     */
    public static List<MapItem> toItems(String overlayId, List<Kml.Feature> features, CotBuilders.Identity me,
                                        Instant now) {
        List<MapItem> out = new ArrayList<>();
        for (int i = 0; i < features.size(); i++) {
            Kml.Feature f = features.get(i);
            String uid = "kml-" + overlayId + "-" + i;
            String title = f.name() == null || f.name().isBlank() ? "Placemark" : f.name().strip();
            String remarks = plainText(f.description());
            Kml.Style st = f.style();
            List<GeoPoint> pts = f.points();
            CotEvent e = switch (f.geometry()) {
                case POINT -> pts.isEmpty() ? null : CotBuilders.spot(uid, title, pts.get(0).latitude(),
                    pts.get(0).longitude(), or(st.iconArgb(), KML_WHITE), false, remarks, me, now);
                case LINE -> pts.size() < 2 ? null : withRemarks(CotBuilders.shape(uid, new TakGraphics.Shape(
                    TakGraphics.ShapeKind.POLYLINE, DrawnShapes.middle(pts), List.of(pts), List.of(),
                    or(st.lineArgb(), KML_WHITE), width(st), TakGraphics.StrokeStyle.SOLID, null, false),
                    title, me, now), remarks);
                case POLYGON -> pts.size() < 3 ? null : withRemarks(CotBuilders.shape(uid, new TakGraphics.Shape(
                    TakGraphics.ShapeKind.POLYGON, DrawnShapes.middle(pts), List.of(pts), List.of(),
                    or(st.lineArgb(), KML_WHITE), width(st), TakGraphics.StrokeStyle.SOLID,
                    st.fill() ? or(st.fillArgb(), KML_WHITE) : null, false), title, me, now), remarks);
            };
            if (e != null) {
                out.add(MapItem.from(e, MapItem.Origin.FILE));
            }
        }
        return out;
    }

    /** KML features for the given items, in folders named after their Overlays category. */
    public static List<Kml.Feature> toFeatures(Collection<MapItem> items) {
        List<Kml.Feature> out = new ArrayList<>();
        for (MapItem item : items) {
            String folder = folder(item);
            TakGraphics.Shape s = item.shapeOrNull();
            if (s == null) {
                out.add(new Kml.Feature(item.title(), item.remarks(), folder, Kml.Geometry.POINT,
                    List.of(item.position()), new Kml.Style(null, null, null, true, item.style().color())));
                continue;
            }
            Kml.Style style = new Kml.Style(s.strokeArgb(), s.strokeWeight(), s.fillArgb(), s.fillArgb() != null, null);
            switch (s.kind()) {
                case POLYLINE, RANGE_BEARING_LINE, FREEHAND -> s.lines().stream().filter(l -> l.size() >= 2).forEach(l ->
                    out.add(new Kml.Feature(item.title(), item.remarks(), folder, Kml.Geometry.LINE, l, style)));
                case POLYGON, RECTANGLE -> s.lines().stream().filter(l -> l.size() >= 3).findFirst().ifPresent(l ->
                    out.add(new Kml.Feature(item.title(), item.remarks(), folder, Kml.Geometry.POLYGON, l, style)));
                case CIRCLE, ELLIPSE, RANGE_BEARING_CIRCLE -> s.rings().forEach(r ->
                    out.add(new Kml.Feature(item.title(), item.remarks(), folder, Kml.Geometry.POLYGON,
                        ring(s.centre(), r), style)));
            }
        }
        return out;
    }

    /** A KML description as plain text: tags dropped, breaks kept, common entities decoded. */
    static String plainText(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String s = BREAK.matcher(html).replaceAll("\n");
        s = TAG.matcher(s).replaceAll("");
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&");
        return s.replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll(" *\n[ \n]*", "\n").strip();
    }

    // the folder an exported item goes in, named like the Overlays category that lists it
    private static String folder(MapItem item) {
        if (item.origin() == MapItem.Origin.FILE) {
            return "File Overlays";
        }
        if (item.shapeOrNull() != null) {
            return "Shapes";
        }
        return switch (item.kind()) {
            case CONTACT -> "Team";
            case SPOT -> "Annotations";
            case MARKER -> "Markers";
        };
    }

    // a circle or ellipse ring as a closed outline, since KML has no curves
    private static List<GeoPoint> ring(GeoPoint centre, TakGraphics.Ring r) {
        List<GeoPoint> pts = new ArrayList<>(RING_POINTS + 1);
        double a = r.alongMetres();
        double b = r.acrossMetres();
        for (int k = 0; k < RING_POINTS; k++) {
            double t = Math.toRadians(360.0 * k / RING_POINTS);
            double radius = a * b / Math.hypot(b * Math.cos(t), a * Math.sin(t));
            pts.add(Geodesy.direct(centre, r.bearingDegrees() + Math.toDegrees(t), radius));
        }
        pts.add(pts.get(0));
        return pts;
    }

    private static CotEvent withRemarks(CotEvent e, String remarks) {
        if (remarks.isEmpty()) {
            return e;
        }
        List<XmlElement> d = new ArrayList<>(e.detail().children());
        d.removeIf(x -> x.name().equals("remarks"));
        d.add(new XmlElement("remarks", Map.of(), List.of(), remarks));
        return e.withDetail(new XmlElement("detail", Map.of(), d, ""));
    }

    private static float width(Kml.Style st) {
        return st.lineWidth() == null ? 1f : Math.max(1f, st.lineWidth());
    }

    private static int or(Integer v, int fallback) {
        return v == null ? fallback : v;
    }
}
