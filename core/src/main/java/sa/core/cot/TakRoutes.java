package sa.core.cot;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/**
 * Routes as ATAK, WinTAK and TAKX send them: a b-m-r event with one link per point in order, checkpoints
 * (b-m-p-w, named CP1, CP2...) and control points (b-m-p-c, unnamed bends), and link_attr for the line and
 * the plan. The Routes pane writes them; received ones list there and draw on the globes.
 */
public final class TakRoutes {

    public static final String TYPE = "b-m-r";
    public static final String CHECKPOINT = "b-m-p-w";
    public static final String CONTROL = "b-m-p-c";
    /** ATAK's own route stale time; archive tells receivers to keep the route after it. */
    public static final Duration STALE = Duration.ofDays(1);
    private static final int WHITE = 0xFFFFFFFF;

    /** One point of a route; only checkpoints carry a name. */
    public record Point(String uid, boolean checkpoint, String name, GeoPoint at) {
    }

    /** How the route is meant to be travelled, in the words ATAK writes and its route details show. */
    public record Plan(String method, String direction, String routeType, String order, String transport,
                       String planning, String prefix) {
        public static final Plan DEFAULT = new Plan("Driving", "Infil", "Primary", "Ascending Check Points",
            "Vehicle", "Infil", "CP");
    }

    public record Route(String uid, String name, List<Point> points, int colorArgb, float strokeWeight, Plan plan) {
        public Route {
            points = List.copyOf(points);
        }

        public List<GeoPoint> line() {
            return points.stream().map(Point::at).toList();
        }

        /** Length along the ground, point to point, for the Routes list. */
        public double lengthMetres() {
            double sum = 0;
            for (int i = 1; i < points.size(); i++) {
                sum += Geodesy.inverse(points.get(i - 1).at(), points.get(i).at()).distanceMetres();
            }
            return sum;
        }
    }

    private TakRoutes() {
    }

    /**
     * ATAK's names for a new route's points: the start is the route's name and SP (VPU driving out, TGT on foot
     * out), the end VDO (EP out, TGT on foot in), and the points between count up from the prefix, or down
     * for descending routes.
     */
    public static List<String> names(String routeName, int count, Plan plan) {
        boolean driving = plan.method().equals("Driving");
        boolean infil = plan.direction().equals("Infil");
        String first = driving ? (infil ? "SP" : "VPU") : (infil ? "SP" : "TGT");
        String last = driving ? (infil ? "VDO" : "EP") : (infil ? "TGT" : "EP");
        boolean descending = plan.order().startsWith("Descending");
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (i == 0) {
                out.add(routeName + " " + first);
            } else if (i == count - 1) {
                out.add(last);
            } else {
                out.add(plan.prefix() + (descending ? count - 1 - i : i));
            }
        }
        return out;
    }

    public static boolean isRoute(CotEvent e) {
        return TYPE.equals(e.type());
    }

    /** The route a b-m-r event carries, or empty if it is not one or has fewer than two readable points. */
    public static Optional<Route> read(CotEvent e) {
        if (!isRoute(e)) {
            return Optional.empty();
        }
        List<Point> pts = new ArrayList<>();
        for (XmlElement link : e.detail().children()) {
            // the creator's own link has no point; only route points do
            String point = link.name().equals("link") ? link.attr("point") : null;
            GeoPoint at = point == null ? null : parse(point);
            if (at == null) {
                continue;
            }
            // ATAK treats a link without a type as a control point and gives it a uid of its own
            boolean checkpoint = CHECKPOINT.equals(link.attr("type"));
            String uid = link.attr("uid") != null ? link.attr("uid") : e.uid() + "." + pts.size();
            String name = checkpoint && link.attr("callsign") != null ? link.attr("callsign") : "";
            pts.add(new Point(uid, checkpoint, name, at));
        }
        if (pts.size() < 2) {
            return Optional.empty();
        }
        XmlElement a = e.detailChild("link_attr").orElse(null);
        Plan d = Plan.DEFAULT;
        Plan plan = a == null ? d : new Plan(or(a.attr("method"), d.method()), or(a.attr("direction"), d.direction()),
            or(a.attr("routetype"), d.routeType()), or(a.attr("order"), d.order()), or(a.attr("type"), d.transport()),
            or(a.attr("planningmethod"), d.planning()), or(a.attr("prefix"), d.prefix()));
        int color = a == null ? WHITE : parseInt(a.attr("color"), WHITE);
        float stroke = a == null ? 3f : (float) parseDouble(a.attr("stroke"), 3);
        return Optional.of(new Route(e.uid(), e.callsign().orElse("Route"), pts, color, stroke, plan));
    }

    /** The b-m-r event for a route, written with the elements and attribute names ATAK reads. */
    public static CotEvent write(Route r, CotBuilders.Identity creator, Instant now) {
        List<XmlElement> d = new ArrayList<>();
        for (Point p : r.points()) {
            d.add(XmlElement.of("link", ordered("uid", p.uid(), "callsign", p.checkpoint() ? p.name() : null,
                "type", p.checkpoint() ? CHECKPOINT : CONTROL, "point", p.at().latitude() + "," + p.at().longitude(),
                "remarks", p.checkpoint() ? "" : null, "relation", "c")));
        }
        Plan plan = r.plan();
        d.add(XmlElement.of("link_attr", ordered("color", Integer.toString(r.colorArgb()),
            "stroke", Integer.toString(Math.round(r.strokeWeight())), "style", "0", "type", plan.transport(),
            "method", plan.method(), "direction", plan.direction(), "routetype", plan.routeType(),
            "order", plan.order(), "planningmethod", plan.planning(), "prefix", plan.prefix())));
        // ATAK writes the line's look again in the shape elements WinTAK and TAKX read
        d.add(XmlElement.of("strokeColor", ordered("value", Integer.toString(r.colorArgb()))));
        d.add(XmlElement.of("strokeWeight", ordered("value", Float.toString(r.strokeWeight()))));
        d.add(XmlElement.of("strokeStyle", ordered("value", "solid")));
        d.add(XmlElement.of("color", ordered("value", Integer.toString(r.colorArgb()))));
        d.add(new XmlElement("__routeinfo", Map.of(), List.of(XmlElement.of("__navcues", Map.of())), ""));
        d.add(XmlElement.of("contact", ordered("callsign", r.name())));
        d.add(XmlElement.of("creator", ordered("uid", creator.uid(), "callsign", creator.callsign(),
            "time", CotXml.formatTime(now), "type", "a-f-G-U-C")));
        d.add(XmlElement.of("remarks", Map.of()));
        d.add(XmlElement.of("archive", Map.of()));
        d.add(XmlElement.of("labels_on", ordered("value", "false")));
        GeoPoint first = r.points().get(0).at();
        return new CotEvent(r.uid(), TYPE, "h-e", now, now, now.plus(STALE), first.latitude(), first.longitude(),
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, new XmlElement("detail", Map.of(), d, ""),
            null, null, null);
    }

    // "lat,lon" or "lat,lon,hae", as ATAK writes link points
    private static GeoPoint parse(String s) {
        String[] f = s.split(",");
        if (f.length < 2) {
            return null;
        }
        try {
            double lat = Double.parseDouble(f[0].strip());
            double lon = Double.parseDouble(f[1].strip());
            if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) {
                return null;
            }
            return GeoPoint.of(lat, lon);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int parseInt(String s, int fallback) {
        try {
            return s == null ? fallback : Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDouble(String s, double fallback) {
        try {
            double v = s == null ? fallback : Double.parseDouble(s.strip());
            return Double.isFinite(v) ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String or(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v;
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
