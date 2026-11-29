package sa.core.shp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sa.core.coord.Utm;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

/** Reads ESRI shapefiles in geographic, UTM or Web Mercator coordinates. */
public final class Shapefile {

    private static final Pattern PARAM = Pattern.compile("PARAMETER\\[\"([A-Za-z_]+)\",\\s*([-0-9.eE]+)\\]");
    private static final double WEB_MERCATOR_RADIUS = 6378137.0;

    /** Turns a shapefile's x and y into latitude and longitude. */
    private interface Projection {
        GeoPoint toGeodetic(double x, double y, double z);
    }

    private Shapefile() {
    }

    /** Reads a .shp file with the .dbf, .prj and .cpg files beside it, each part of a shape as its own feature. */
    public static List<Kml.Feature> read(Path shp) throws IOException {
        String file = shp.getFileName().toString();
        String base = file.substring(0, file.length() - 4);
        Projection projection = projection(sibling(shp, base, ".prj"));
        Path cpg = sibling(shp, base, ".cpg");
        Charset charset = StandardCharsets.ISO_8859_1;
        if (cpg != null) {
            try {
                charset = Charset.forName(Files.readString(cpg, StandardCharsets.US_ASCII).strip());
            } catch (IllegalArgumentException e) {
                charset = StandardCharsets.ISO_8859_1;
            }
        }
        Path dbf = sibling(shp, base, ".dbf");
        List<Map<String, String>> rows = dbf == null ? List.of() : table(Files.readAllBytes(dbf), charset);
        return shapes(Files.readAllBytes(shp), rows, projection);
    }

    private static Path sibling(Path shp, String base, String ext) {
        for (String e : new String[] {ext, ext.toUpperCase(Locale.ROOT)}) {
            Path p = shp.resolveSibling(base + e);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private static List<Kml.Feature> shapes(byte[] data, List<Map<String, String>> rows, Projection proj)
            throws IOException {
        ByteBuffer b = ByteBuffer.wrap(data);
        if (data.length < 100 || b.order(ByteOrder.BIG_ENDIAN).getInt(0) != 9994) {
            throw new IOException("not a shapefile");
        }
        List<Kml.Feature> out = new ArrayList<>();
        int pos = 100;
        int record = 0;
        while (pos + 8 <= data.length) {
            int start = pos + 8;
            int end = start + b.order(ByteOrder.BIG_ENDIAN).getInt(pos + 4) * 2;
            if (end > data.length || end < start + 4) {
                break;
            }
            b.order(ByteOrder.LITTLE_ENDIAN);
            Map<String, String> attrs = record < rows.size() ? rows.get(record) : Map.of();
            String name = name(attrs);
            String desc = description(attrs);
            int type = b.getInt(start);
            switch (type) {
                case 1, 11, 21 -> {
                    double z = type == 11 ? b.getDouble(start + 20) : Double.NaN;
                    out.add(feature(name, desc, Kml.Geometry.POINT,
                        List.of(proj.toGeodetic(b.getDouble(start + 4), b.getDouble(start + 12), z))));
                }
                case 8, 18, 28 -> {
                    int n = b.getInt(start + 36);
                    for (int i = 0; i < n; i++) {
                        int at = start + 40 + 16 * i;
                        double z = type == 18 ? b.getDouble(start + 40 + 16 * n + 16 + 8 * i) : Double.NaN;
                        out.add(feature(name, desc, Kml.Geometry.POINT,
                            List.of(proj.toGeodetic(b.getDouble(at), b.getDouble(at + 8), z))));
                    }
                }
                case 3, 13, 23, 5, 15, 25 -> parts(b, start, type, name, desc, proj, out);
                default -> {
                }
            }
            pos = end;
            record++;
        }
        return out;
    }

    // Adds each part of a polyline as a line, and each outer ring of a polygon as a polygon.
    private static void parts(ByteBuffer b, int start, int type, String name, String desc, Projection proj,
                              List<Kml.Feature> out) {
        int parts = b.getInt(start + 36);
        int points = b.getInt(start + 40);
        int first = start + 44 + 4 * parts;
        boolean hasZ = type == 13 || type == 15;
        boolean polygon = type == 5 || type == 15 || type == 25;
        for (int p = 0; p < parts; p++) {
            int from = b.getInt(start + 44 + 4 * p);
            int to = p + 1 < parts ? b.getInt(start + 44 + 4 * (p + 1)) : points;
            List<GeoPoint> pts = new ArrayList<>();
            double area = 0;
            for (int i = from; i < to; i++) {
                double x = b.getDouble(first + 16 * i);
                double y = b.getDouble(first + 16 * i + 8);
                if (i + 1 < to) {
                    area += x * b.getDouble(first + 16 * (i + 1) + 8) - b.getDouble(first + 16 * (i + 1)) * y;
                }
                double z = hasZ ? b.getDouble(first + 16 * points + 16 + 8 * i) : Double.NaN;
                pts.add(proj.toGeodetic(x, y, z));
            }
            // Outer rings run clockwise, so holes, which run the other way, are left out.
            if (polygon && area > 0) {
                continue;
            }
            out.add(feature(name, desc, polygon ? Kml.Geometry.POLYGON : Kml.Geometry.LINE, pts));
        }
    }

    private static Kml.Feature feature(String name, String desc, Kml.Geometry g, List<GeoPoint> pts) {
        return new Kml.Feature(name, desc, null, pts.size() == 1 ? Kml.Geometry.POINT : g, pts, Kml.Style.NONE);
    }

    // The attribute that names a shape, or null.
    private static String name(Map<String, String> attrs) {
        for (Map.Entry<String, String> e : attrs.entrySet()) {
            String k = e.getKey().toLowerCase(Locale.ROOT);
            if ((k.equals("name") || k.equals("title") || k.equals("label") || k.equals("callsign"))
                && !e.getValue().isBlank()) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String description(Map<String, String> attrs) {
        StringBuilder sb = new StringBuilder();
        attrs.forEach((k, v) -> {
            String key = k.toLowerCase(Locale.ROOT);
            if (!v.isBlank() && !key.equals("name") && !key.equals("title") && !key.equals("label")
                && !key.equals("callsign")) {
                sb.append(sb.isEmpty() ? "" : "\n").append(k).append(": ").append(v);
            }
        });
        return sb.isEmpty() ? null : sb.toString();
    }

    // Reads a dBase table's rows as field name to text.
    private static List<Map<String, String>> table(byte[] d, Charset cs) {
        if (d.length < 32) {
            return List.of();
        }
        ByteBuffer b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        int records = b.getInt(4);
        int headerLength = b.getShort(8) & 0xFFFF;
        int recordLength = b.getShort(10) & 0xFFFF;
        List<String> names = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        for (int off = 32; off + 32 <= Math.min(headerLength, d.length) && d[off] != 0x0D; off += 32) {
            int len = 0;
            while (len < 11 && d[off + len] != 0) {
                len++;
            }
            names.add(new String(d, off, len, StandardCharsets.US_ASCII));
            widths.add(d[off + 16] & 0xFF);
        }
        List<Map<String, String>> rows = new ArrayList<>();
        for (int r = 0; r < records; r++) {
            int p = headerLength + r * recordLength;
            if (p + recordLength > d.length) {
                break;
            }
            p++;
            Map<String, String> row = new LinkedHashMap<>();
            for (int f = 0; f < names.size(); f++) {
                row.put(names.get(f), new String(d, p, widths.get(f), cs).strip());
                p += widths.get(f);
            }
            rows.add(row);
        }
        return rows;
    }

    // The projection a .prj file names, as long as it is geographic, UTM or Web Mercator.
    private static Projection projection(Path prj) throws IOException {
        if (prj == null) {
            return (x, y, z) -> new GeoPoint(y, x, z);
        }
        String wkt = Files.readString(prj, StandardCharsets.ISO_8859_1);
        if (!wkt.startsWith("PROJCS")) {
            return (x, y, z) -> new GeoPoint(y, x, z);
        }
        if (wkt.contains("Mercator_Auxiliary_Sphere") || wkt.contains("Pseudo-Mercator")
            || wkt.contains("Popular Visualisation")) {
            return (x, y, z) -> new GeoPoint(
                Math.toDegrees(2 * Math.atan(Math.exp(y / WEB_MERCATOR_RADIUS)) - Math.PI / 2),
                Math.toDegrees(x / WEB_MERCATOR_RADIUS), z);
        }
        Map<String, Double> params = new LinkedHashMap<>();
        Matcher m = PARAM.matcher(wkt);
        while (m.find()) {
            params.put(m.group(1).toLowerCase(Locale.ROOT), Double.parseDouble(m.group(2)));
        }
        double cm = params.getOrDefault("central_meridian", Double.NaN);
        double fn = params.getOrDefault("false_northing", Double.NaN);
        double zone = (cm + 183) / 6;
        if (wkt.contains("Transverse_Mercator") && params.getOrDefault("false_easting", 0.0) == 500_000
            && params.getOrDefault("scale_factor", 0.0) == 0.9996 && params.getOrDefault("latitude_of_origin", 1.0) == 0
            && (fn == 0 || fn == 10_000_000) && zone == Math.rint(zone) && zone >= 1 && zone <= 60) {
            boolean north = fn == 0;
            return (x, y, z) -> Utm.toGeodetic(new Utm.Coordinate((int) zone, north, x, y)).withHeight(z);
        }
        throw new IOException("its projection is not one TAS II reads yet; save it in WGS 84 or UTM and import again");
    }
}
