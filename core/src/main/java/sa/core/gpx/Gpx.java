package sa.core.gpx;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import sa.core.cot.TakRoutes;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

/** Reads and writes GPX 1.1. */
public final class Gpx {

    private static final XMLInputFactory FACTORY = XMLInputFactory.newFactory();

    static {
        FACTORY.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        FACTORY.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        FACTORY.setProperty(XMLInputFactory.IS_COALESCING, true);
    }

    private Gpx() {
    }

    /** Reads waypoints as points, and routes and track segments as lines. */
    public static List<Kml.Feature> read(byte[] gpx) throws IOException {
        List<Kml.Feature> out = new ArrayList<>();
        Deque<String> path = new ArrayDeque<>();
        // The open waypoint, route or track and the point being read.
        String name = null;
        String desc = null;
        String pointName = null;
        String pointDesc = null;
        double lat = 0;
        double lon = 0;
        double ele = Double.NaN;
        List<GeoPoint> points = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        try {
            XMLStreamReader r = FACTORY.createXMLStreamReader(new ByteArrayInputStream(gpx));
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String tag = r.getLocalName();
                    if (path.size() > 64) {
                        throw new IOException("GPX nested too deep");
                    }
                    path.push(tag);
                    text.setLength(0);
                    switch (tag) {
                        case "wpt", "rtept", "trkpt" -> {
                            lat = Double.parseDouble(r.getAttributeValue(null, "lat"));
                            lon = Double.parseDouble(r.getAttributeValue(null, "lon"));
                            ele = Double.NaN;
                            pointName = null;
                            pointDesc = null;
                        }
                        case "rte", "trk" -> {
                            name = null;
                            desc = null;
                            points.clear();
                        }
                        case "trkseg" -> points.clear();
                        default -> {
                        }
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    text.append(r.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String tag = path.pop();
                    String parent = path.peek();
                    String value = text.toString().strip();
                    text.setLength(0);
                    switch (tag) {
                        case "name", "desc" -> {
                            boolean point = "wpt".equals(parent) || "rtept".equals(parent) || "trkpt".equals(parent);
                            boolean whole = "rte".equals(parent) || "trk".equals(parent);
                            if (point && tag.equals("name")) {
                                pointName = value;
                            } else if (point) {
                                pointDesc = value;
                            } else if (whole && tag.equals("name")) {
                                name = value;
                            } else if (whole) {
                                desc = value;
                            }
                        }
                        case "ele" -> ele = value.isEmpty() ? Double.NaN : Double.parseDouble(value);
                        case "wpt" -> out.add(new Kml.Feature(pointName, pointDesc, null, Kml.Geometry.POINT,
                            List.of(new GeoPoint(lat, lon, ele)), Kml.Style.NONE));
                        case "rtept", "trkpt" -> points.add(new GeoPoint(lat, lon, ele));
                        case "rte", "trkseg" -> {
                            if (!points.isEmpty()) {
                                out.add(new Kml.Feature(name, desc, null,
                                    points.size() == 1 ? Kml.Geometry.POINT : Kml.Geometry.LINE, points, Kml.Style.NONE));
                            }
                            points.clear();
                        }
                        default -> {
                        }
                    }
                }
            }
        } catch (XMLStreamException | NumberFormatException | NullPointerException e) {
            throw new IOException("not a readable GPX file: " + e.getMessage(), e);
        }
        return out;
    }

    /** Writes points as waypoints, and lines and polygons as tracks. */
    public static String write(String documentName, List<Kml.Feature> features, String creator, Instant now) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"").append(esc(creator))
            .append("\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        sb.append("  <metadata><name>").append(esc(documentName)).append("</name><time>")
            .append(DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(ChronoUnit.SECONDS)))
            .append("</time></metadata>\n");
        for (Kml.Feature f : features) {
            if (f.geometry() == Kml.Geometry.POINT && !f.points().isEmpty()) {
                sb.append("  <wpt").append(latLon(f.points().get(0))).append('>');
                appendPoint(sb, f.points().get(0), f.name(), f.description());
                sb.append("</wpt>\n");
            }
        }
        for (Kml.Feature f : features) {
            if (f.geometry() != Kml.Geometry.POINT && f.points().size() > 1) {
                sb.append("  <trk>");
                appendPoint(sb, new GeoPoint(0, 0, Double.NaN), f.name(), f.description());
                sb.append("<trkseg>\n");
                List<GeoPoint> pts = new ArrayList<>(f.points());
                if (f.geometry() == Kml.Geometry.POLYGON && !pts.get(0).equals(pts.get(pts.size() - 1))) {
                    pts.add(pts.get(0));
                }
                for (GeoPoint p : pts) {
                    sb.append("    <trkpt").append(latLon(p)).append('>');
                    appendPoint(sb, p, null, null);
                    sb.append("</trkpt>\n");
                }
                sb.append("  </trkseg></trk>\n");
            }
        }
        return sb.append("</gpx>\n").toString();
    }

    // Writes the elevation, name and description elements GPX expects in that order.
    private static void appendPoint(StringBuilder sb, GeoPoint p, String name, String desc) {
        if (p.hasHeight()) {
            sb.append(String.format(Locale.ROOT, "<ele>%.2f</ele>", p.heightHae()));
        }
        if (name != null && !name.isBlank()) {
            sb.append("<name>").append(esc(name)).append("</name>");
        }
        if (desc != null && !desc.isBlank()) {
            sb.append("<desc>").append(esc(desc)).append("</desc>");
        }
    }

    public static String route(TakRoutes.Route r, String creator, Instant now) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"").append(esc(creator))
            .append("\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
        sb.append("  <metadata><name>").append(esc(r.name())).append("</name><time>")
            .append(DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(ChronoUnit.SECONDS)))
            .append("</time></metadata>\n");
        // GPX puts waypoints before routes.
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
