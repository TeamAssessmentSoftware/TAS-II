package sa.core.csv;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

/** Reads and writes map features as comma-separated values with a header row. */
public final class Csv {

    private static final List<String> LAT = List.of("latitude", "lat", "y");
    private static final List<String> LON = List.of("longitude", "lon", "long", "lng", "x");
    private static final List<String> NAME = List.of("name", "title", "callsign", "label");
    private static final List<String> HEIGHT = List.of("height", "altitude", "alt", "elevation", "ele", "hae", "z");
    private static final List<String> DESC = List.of("description", "desc", "remarks", "notes", "comment");
    private static final List<String> KIND = List.of("kind", "geometry");
    private static final List<String> PART = List.of("part", "feature");

    private Csv() {
    }

    /** Reads rows with a latitude and longitude as points, joining rows of one line or polygon. */
    public static List<Kml.Feature> read(String text) throws IOException {
        String body = text.startsWith("﻿") ? text.substring(1) : text;
        int firstLine = body.indexOf('\n');
        String header = firstLine < 0 ? body : body.substring(0, firstLine);
        char sep = separator(header);
        List<List<String>> rows = rows(body, sep);
        if (rows.isEmpty()) {
            throw new IOException("the file is empty");
        }
        Map<String, Integer> cols = new java.util.HashMap<>();
        List<String> names = rows.get(0);
        for (int i = 0; i < names.size(); i++) {
            cols.putIfAbsent(names.get(i).strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", ""), i);
        }
        int lat = column(cols, LAT);
        int lon = column(cols, LON);
        if (lat < 0 || lon < 0) {
            throw new IOException("no latitude and longitude columns in the header row");
        }
        int name = column(cols, NAME);
        int height = column(cols, HEIGHT);
        int desc = column(cols, DESC);
        int kind = column(cols, KIND);
        int part = column(cols, PART);
        List<Kml.Feature> out = new ArrayList<>();
        String openKey = null;
        List<GeoPoint> open = new ArrayList<>();
        Kml.Feature openFirst = null;
        for (List<String> row : rows.subList(1, rows.size())) {
            String la = cell(row, lat);
            String lo = cell(row, lon);
            if (la.isEmpty() || lo.isEmpty()) {
                continue;
            }
            GeoPoint p;
            try {
                String h = cell(row, height);
                p = new GeoPoint(Double.parseDouble(la), Double.parseDouble(lo), h.isEmpty() ? Double.NaN
                    : Double.parseDouble(h));
            } catch (IllegalArgumentException e) {
                throw new IOException("row " + (out.size() + 2) + " has a number that cannot be read", e);
            }
            String n = blankToNull(cell(row, name));
            String d = blankToNull(cell(row, desc));
            Kml.Geometry g = geometry(cell(row, kind));
            if (g == Kml.Geometry.POINT) {
                openKey = flush(out, openFirst, open);
                openFirst = null;
                out.add(new Kml.Feature(n, d, null, g, List.of(p), Kml.Style.NONE));
                continue;
            }
            String key = g + "|" + cell(row, part) + "|" + n;
            if (!key.equals(openKey)) {
                flush(out, openFirst, open);
                openKey = key;
                openFirst = new Kml.Feature(n, d, null, g, List.of(p), Kml.Style.NONE);
            }
            open.add(p);
        }
        flush(out, openFirst, open);
        return out;
    }

    /** Writes each point as a row, and each line or polygon as one row per corner sharing a part number. */
    public static String write(List<Kml.Feature> features) {
        StringBuilder sb = new StringBuilder("name,kind,part,latitude,longitude,height,description\r\n");
        int part = 0;
        for (Kml.Feature f : features) {
            part++;
            for (GeoPoint p : f.points()) {
                sb.append(quote(f.name())).append(',').append(f.geometry().name().toLowerCase(Locale.ROOT))
                    .append(',').append(part).append(',')
                    .append(String.format(Locale.ROOT, "%.8f,%.8f,", p.latitude(), p.longitude()))
                    .append(p.hasHeight() ? String.format(Locale.ROOT, "%.2f", p.heightHae()) : "").append(',')
                    .append(quote(f.description())).append("\r\n");
            }
        }
        return sb.toString();
    }

    // Adds the line or polygon being collected, and returns null for the next key.
    private static String flush(List<Kml.Feature> out, Kml.Feature first, List<GeoPoint> points) {
        if (first != null && !points.isEmpty()) {
            Kml.Geometry g = points.size() == 1 ? Kml.Geometry.POINT : first.geometry();
            out.add(new Kml.Feature(first.name(), first.description(), null, g, points, Kml.Style.NONE));
        }
        points.clear();
        return null;
    }

    private static Kml.Geometry geometry(String kind) {
        return switch (kind.strip().toLowerCase(Locale.ROOT)) {
            case "line", "linestring", "route", "track" -> Kml.Geometry.LINE;
            case "polygon", "area" -> Kml.Geometry.POLYGON;
            default -> Kml.Geometry.POINT;
        };
    }

    // The separator used most in the header row, among comma, semicolon and tab.
    private static char separator(String header) {
        char best = ',';
        long most = -1;
        for (char c : new char[] {',', ';', '\t'}) {
            long n = header.chars().filter(ch -> ch == c).count();
            if (n > most) {
                most = n;
                best = c;
            }
        }
        return best;
    }

    // Splits text into rows of fields, with quoted fields holding separators, quotes and line breaks.
    private static List<List<String>> rows(String text, char sep) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else if (c != '\r') {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == sep) {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\n') {
                row.add(field.toString());
                field.setLength(0);
                if (!(row.size() == 1 && row.get(0).isBlank())) {
                    rows.add(row);
                }
                row = new ArrayList<>();
            } else if (c != '\r') {
                field.append(c);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    private static int column(Map<String, Integer> cols, List<String> names) {
        for (String n : names) {
            Integer i = cols.get(n);
            if (i != null) {
                return i;
            }
        }
        return -1;
    }

    private static String cell(List<String> row, int i) {
        return i >= 0 && i < row.size() ? row.get(i).strip() : "";
    }

    private static String blankToNull(String s) {
        return s.isBlank() ? null : s;
    }

    private static String quote(String s) {
        if (s == null) {
            return "";
        }
        return s.matches(".*[,\"\r\n;].*") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
