package sa.core.gpx;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import sa.core.cot.TakRoutes;
import sa.core.geo.GeoPoint;

/**
 * GPX 1.1 for Routes ▸ Export, the format GPS units and most map apps read: the route as one rte with every
 * point in order, and its checkpoints again as named wpt, as TAKX 5.8 exports them.
 */
public final class Gpx {

    private Gpx() {
    }

    public static String route(TakRoutes.Route r, String creator, Instant now) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"").append(esc(creator))
            .append("\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        sb.append("  <metadata><name>").append(esc(r.name())).append("</name><time>")
            .append(DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(ChronoUnit.SECONDS)))
            .append("</time></metadata>\n");
        // GPX wants waypoints before routes
        for (TakRoutes.Point p : r.points()) {
            if (p.checkpoint()) {
                sb.append("  <wpt").append(latLon(p.at())).append("><name>").append(esc(p.name()))
                    .append("</name></wpt>\n");
            }
        }
        sb.append("  <rte>\n    <name>").append(esc(r.name())).append("</name>\n");
        for (TakRoutes.Point p : r.points()) {
            sb.append("    <rtept").append(latLon(p.at())).append("/>\n");
        }
        return sb.append("  </rte>\n</gpx>\n").toString();
    }

    private static String latLon(GeoPoint p) {
        return String.format(Locale.ROOT, " lat=\"%.8f\" lon=\"%.8f\"", p.latitude(), p.longitude());
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
