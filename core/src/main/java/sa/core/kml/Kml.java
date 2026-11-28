package sa.core.kml;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import sa.core.geo.GeoPoint;

/**
 * Reads and writes KML and KMZ, the files Maps ▸ KML/KMZ Import and Export and drag and drop on a globe
 * use. Reading keeps what a TAK map shows: each Placemark's name, description and folder, its points,
 * lines and polygon outlines (MultiGeometry split into parts), and the line, fill and icon colours its
 * style gives. Colours come out as ARGB; KML writes them aabbggrr.
 */
public final class Kml {

    // a KMZ may not unpack to more than this, so a crafted archive cannot fill the memory
    static final long MAX_KML_BYTES = 64L * 1024 * 1024;
    private static final int MAX_DEPTH = 64;
    private static final XMLInputFactory FACTORY = XMLInputFactory.newFactory();

    static {
        FACTORY.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        FACTORY.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        FACTORY.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        FACTORY.setProperty(XMLInputFactory.IS_COALESCING, true);
    }

    public enum Geometry { POINT, LINE, POLYGON }

    /** Colours as ARGB, null where the style says nothing; {@code fill} false means an outline-only polygon. */
    public record Style(Integer lineArgb, Float lineWidth, Integer fillArgb, boolean fill, Integer iconArgb) {
        static final Style NONE = new Style(null, null, null, true, null);
    }

    /** One drawable part of a Placemark: a point, a line or a polygon's outer ring. */
    public record Feature(String name, String description, String folder, Geometry geometry, List<GeoPoint> points,
                          Style style) {
        public Feature {
            points = List.copyOf(points);
        }
    }

    private Kml() {
    }

    /** Reads a .kml or .kmz file; a KMZ is recognised by its zip header whatever it is called. */
    public static List<Feature> read(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length > 1 && bytes[0] == 'P' && bytes[1] == 'K') {
            bytes = kmlFromKmz(bytes);
        }
        return parse(bytes);
    }

    /** Reads KML text. */
    public static List<Feature> parse(byte[] kml) throws IOException {
        Node root;
        try {
            XMLStreamReader r;
            synchronized (FACTORY) {
                r = FACTORY.createXMLStreamReader(new ByteArrayInputStream(kml));
            }
            try {
                root = tree(r);
            } finally {
                r.close();
            }
        } catch (XMLStreamException e) {
            throw new IOException("not readable KML: " + e.getMessage(), e);
        }
        Map<String, Style> styles = new HashMap<>();
        Map<String, String> styleMaps = new HashMap<>();
        collectStyles(root, styles, styleMaps);
        List<Feature> out = new ArrayList<>();
        walk(root, null, styles, styleMaps, out);
        return out;
    }

    // the KML inside a KMZ: doc.kml if there is one, else the first .kml entry, as Google Earth reads it
    private static byte[] kmlFromKmz(byte[] kmz) throws IOException {
        byte[] first = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(kmz))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                String name = e.getName().toLowerCase(Locale.ROOT);
                if (e.isDirectory() || !name.endsWith(".kml")) {
                    continue;
                }
                byte[] data = readCapped(zip);
                if (name.equals("doc.kml") || name.endsWith("/doc.kml")) {
                    return data;
                }
                if (first == null) {
                    first = data;
                }
            }
        }
        if (first == null) {
            throw new IOException("the KMZ holds no .kml file");
        }
        return first;
    }

    private static byte[] readCapped(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
            if (out.size() > MAX_KML_BYTES) {
                throw new IOException("the KML inside the KMZ is larger than " + MAX_KML_BYTES / (1024 * 1024) + " MB");
            }
        }
        return out.toByteArray();
    }

    // a small element tree by local name, so KML 2.0, 2.1, 2.2 and files without a namespace all read alike
    private record Node(String name, Map<String, String> attrs, List<Node> children, StringBuilder text) {
        Node child(String n) {
            for (Node c : children) {
                if (c.name.equals(n)) {
                    return c;
                }
            }
            return null;
        }

        String childText(String n) {
            Node c = child(n);
            return c == null ? null : c.text.toString().trim();
        }
    }

    private static Node tree(XMLStreamReader r) throws XMLStreamException {
        Deque<Node> stack = new ArrayDeque<>();
        Node root = new Node("#root", Map.of(), new ArrayList<>(), new StringBuilder());
        stack.push(root);
        while (r.hasNext()) {
            switch (r.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    if (stack.size() > MAX_DEPTH) {
                        throw new XMLStreamException("KML nested deeper than " + MAX_DEPTH);
                    }
                    Map<String, String> attrs = new LinkedHashMap<>();
                    for (int i = 0; i < r.getAttributeCount(); i++) {
                        attrs.put(r.getAttributeLocalName(i), r.getAttributeValue(i));
                    }
                    Node n = new Node(r.getLocalName(), attrs, new ArrayList<>(), new StringBuilder());
                    stack.peek().children.add(n);
                    stack.push(n);
                }
                case XMLStreamConstants.END_ELEMENT -> stack.pop();
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE ->
                    stack.peek().text.append(r.getText());
                default -> {
                }
            }
        }
        return root;
    }

    private static void collectStyles(Node n, Map<String, Style> styles, Map<String, String> styleMaps) {
        for (Node c : n.children) {
            String id = c.attrs.get("id");
            if (c.name.equals("Style") && id != null) {
                styles.put(id, style(c));
            } else if (c.name.equals("StyleMap") && id != null) {
                for (Node pair : c.children) {
                    if (pair.name.equals("Pair") && "normal".equals(pair.childText("key"))) {
                        String url = pair.childText("styleUrl");
                        if (url != null) {
                            styleMaps.put(id, url);
                        }
                    }
                }
            }
            collectStyles(c, styles, styleMaps);
        }
    }

    private static Style style(Node s) {
        Node line = s.child("LineStyle");
        Node poly = s.child("PolyStyle");
        Node icon = s.child("IconStyle");
        Float width = null;
        if (line != null && line.childText("width") != null) {
            try {
                width = Float.parseFloat(line.childText("width"));
            } catch (NumberFormatException e) {
                // a width that is not a number leaves the default
            }
        }
        boolean fill = poly == null || !"0".equals(poly.childText("fill"));
        return new Style(line == null ? null : color(line.childText("color")), width,
            poly == null ? null : color(poly.childText("color")), fill,
            icon == null ? null : color(icon.childText("color")));
    }

    /** KML's aabbggrr hex as ARGB, or null when absent or not a colour. */
    static Integer color(String abgr) {
        if (abgr == null || abgr.length() != 8) {
            return null;
        }
        try {
            long v = Long.parseLong(abgr, 16);
            int a = (int) (v >>> 24) & 0xFF;
            int b = (int) (v >>> 16) & 0xFF;
            int g = (int) (v >>> 8) & 0xFF;
            int r = (int) v & 0xFF;
            return (a << 24) | (r << 16) | (g << 8) | b;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void walk(Node n, String folder, Map<String, Style> styles, Map<String, String> styleMaps,
                             List<Feature> out) {
        for (Node c : n.children) {
            switch (c.name) {
                case "Folder", "Document" -> {
                    String name = c.childText("name");
                    walk(c, c.name.equals("Folder") && name != null && !name.isEmpty() ? name : folder, styles,
                        styleMaps, out);
                }
                case "Placemark" -> placemark(c, folder, styles, styleMaps, out);
                default -> walk(c, folder, styles, styleMaps, out);
            }
        }
    }

    private static void placemark(Node p, String folder, Map<String, Style> styles, Map<String, String> styleMaps,
                                  List<Feature> out) {
        String name = p.childText("name") == null ? "" : p.childText("name");
        String description = p.childText("description") == null ? "" : p.childText("description");
        Style style = Style.NONE;
        String url = p.childText("styleUrl");
        if (url != null && url.startsWith("#")) {
            String id = url.substring(1);
            String mapped = styleMaps.get(id);
            if (mapped != null && mapped.startsWith("#")) {
                id = mapped.substring(1);
            }
            style = styles.getOrDefault(id, Style.NONE);
        }
        Node inline = p.child("Style");
        if (inline != null) {
            style = merge(style, style(inline));
        }
        geometries(p, name, description, folder, style, out);
    }

    // an inline Style overrides the shared one only where it says something
    private static Style merge(Style base, Style over) {
        return new Style(over.lineArgb() != null ? over.lineArgb() : base.lineArgb(),
            over.lineWidth() != null ? over.lineWidth() : base.lineWidth(),
            over.fillArgb() != null ? over.fillArgb() : base.fillArgb(),
            over.fill() && base.fill(),
            over.iconArgb() != null ? over.iconArgb() : base.iconArgb());
    }

    private static void geometries(Node n, String name, String description, String folder, Style style,
                                   List<Feature> out) {
        for (Node c : n.children) {
            switch (c.name) {
                case "Point" -> add(out, name, description, folder, Geometry.POINT, coords(c), style);
                case "LineString" -> add(out, name, description, folder, Geometry.LINE, coords(c), style);
                case "LinearRing" -> add(out, name, description, folder, Geometry.POLYGON, coords(c), style);
                case "Polygon" -> {
                    Node outer = c.child("outerBoundaryIs");
                    Node ring = outer == null ? null : outer.child("LinearRing");
                    if (ring != null) {
                        add(out, name, description, folder, Geometry.POLYGON, coords(ring), style);
                    }
                }
                case "MultiGeometry" -> geometries(c, name, description, folder, style, out);
                default -> {
                }
            }
        }
    }

    private static void add(List<Feature> out, String name, String description, String folder, Geometry g,
                            List<GeoPoint> pts, Style style) {
        int needed = g == Geometry.POINT ? 1 : g == Geometry.LINE ? 2 : 3;
        if (pts.size() >= needed) {
            out.add(new Feature(name, description, folder, g, g == Geometry.POINT ? pts.subList(0, 1) : pts, style));
        }
    }

    // "lon,lat[,alt]" tuples separated by white space; a broken tuple is skipped, the rest still count
    private static List<GeoPoint> coords(Node geometry) {
        String text = geometry.childText("coordinates");
        List<GeoPoint> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String tuple : text.trim().split("\\s+")) {
            String[] f = tuple.split(",");
            if (f.length < 2) {
                continue;
            }
            try {
                double lon = Double.parseDouble(f[0]);
                double lat = Double.parseDouble(f[1]);
                double alt = f.length > 2 ? Double.parseDouble(f[2]) : Double.NaN;
                if (lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180) {
                    out.add(new GeoPoint(lat, lon, alt));
                }
            } catch (NumberFormatException e) {
                // as above: one bad tuple does not lose the shape
            }
        }
        return out;
    }

    /** Writes features as a KML document grouped by folder, with one style per distinct look. */
    public static String write(String documentName, List<Feature> features) {
        StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n");
        sb.append("<name>").append(esc(documentName)).append("</name>\n");
        Map<Style, String> ids = new LinkedHashMap<>();
        for (Feature f : features) {
            ids.computeIfAbsent(f.style(), s -> "s" + (ids.size() + 1));
        }
        ids.forEach((s, id) -> {
            sb.append("<Style id=\"").append(id).append("\">");
            if (s.iconArgb() != null) {
                sb.append("<IconStyle><color>").append(abgr(s.iconArgb())).append("</color></IconStyle>");
            }
            if (s.lineArgb() != null) {
                sb.append("<LineStyle><color>").append(abgr(s.lineArgb())).append("</color>");
                if (s.lineWidth() != null) {
                    sb.append("<width>").append(s.lineWidth()).append("</width>");
                }
                sb.append("</LineStyle>");
            }
            if (s.fillArgb() != null || !s.fill()) {
                sb.append("<PolyStyle>");
                if (s.fillArgb() != null) {
                    sb.append("<color>").append(abgr(s.fillArgb())).append("</color>");
                }
                sb.append("<fill>").append(s.fill() ? 1 : 0).append("</fill></PolyStyle>");
            }
            sb.append("</Style>\n");
        });
        Map<String, List<Feature>> byFolder = new LinkedHashMap<>();
        for (Feature f : features) {
            byFolder.computeIfAbsent(f.folder() == null ? "" : f.folder(), k -> new ArrayList<>()).add(f);
        }
        byFolder.forEach((folder, fs) -> {
            if (!folder.isEmpty()) {
                sb.append("<Folder><name>").append(esc(folder)).append("</name>\n");
            }
            for (Feature f : fs) {
                sb.append("<Placemark><name>").append(esc(f.name())).append("</name>");
                if (!f.description().isEmpty()) {
                    sb.append("<description>").append(esc(f.description())).append("</description>");
                }
                sb.append("<styleUrl>#").append(ids.get(f.style())).append("</styleUrl>");
                switch (f.geometry()) {
                    case POINT -> sb.append("<Point><coordinates>").append(tuple(f.points().get(0)))
                        .append("</coordinates></Point>");
                    case LINE -> sb.append("<LineString><coordinates>").append(tuples(f.points()))
                        .append("</coordinates></LineString>");
                    case POLYGON -> {
                        List<GeoPoint> ring = new ArrayList<>(f.points());
                        GeoPoint a = ring.get(0);
                        GeoPoint z = ring.get(ring.size() - 1);
                        if (a.latitude() != z.latitude() || a.longitude() != z.longitude()) {
                            ring.add(a);
                        }
                        sb.append("<Polygon><outerBoundaryIs><LinearRing><coordinates>").append(tuples(ring))
                            .append("</coordinates></LinearRing></outerBoundaryIs></Polygon>");
                    }
                }
                sb.append("</Placemark>\n");
            }
            if (!folder.isEmpty()) {
                sb.append("</Folder>\n");
            }
        });
        return sb.append("</Document>\n</kml>\n").toString();
    }

    /** KMZ: the same KML zipped as doc.kml, which Google Earth and every TAK client open. */
    public static byte[] writeKmz(String documentName, List<Feature> features) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("doc.kml"));
            zip.write(write(documentName, features).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    private static String tuples(List<GeoPoint> pts) {
        StringBuilder sb = new StringBuilder();
        for (GeoPoint p : pts) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(tuple(p));
        }
        return sb.toString();
    }

    private static String tuple(GeoPoint p) {
        return p.hasHeight() ? p.longitude() + "," + p.latitude() + "," + p.heightHae()
            : p.longitude() + "," + p.latitude();
    }

    private static String abgr(int argb) {
        return String.format(Locale.ROOT, "%02x%02x%02x%02x", (argb >>> 24) & 0xFF, argb & 0xFF, (argb >>> 8) & 0xFF,
            (argb >>> 16) & 0xFF);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
