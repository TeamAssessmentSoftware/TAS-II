package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import sa.core.coord.Gars;
import sa.core.coord.Mgrs;
import sa.core.coord.Utm;
import sa.core.geo.GeoPoint;

/** Draws the Lat/Lon, GARS and MGRS grid overlays over the globe. */
final class Grids {

    private static final double[] DEGREE_STEPS = {30, 15, 10, 5, 2, 1, 0.5, 0.25, 1 / 6.0, 1 / 12.0, 1 / 30.0,
        1 / 60.0, 1 / 120.0, 1 / 360.0};
    private static final int SAMPLES = 48;
    private static final int MAX_LABELS = 2048;
    // Room around a label's text for its dark outline.
    private static final int LABEL_PAD_PX = 2;
    private static final float OUTLINE_WIDTH_PX = 2.5f;
    private static final Color OUTLINE = new Color(0, 0, 0, 200);
    // Dark band under every grid line so it reads on bright imagery.
    private static final Color CASING = new Color(0, 0, 0, 90);
    private static final float CASING_EXTRA_PX = 2f;
    private static final Color SQUARE_LABEL = new Color(120, 240, 255);
    // Meters along one degree of latitude, near enough for choosing a grid spacing.
    private static final double METERS_PER_DEGREE_LAT = 111_320.0;
    // Wanted screen distance between lines of latitude and longitude.
    private static final double LAT_LON_SPACING_PX = 140;
    // Gap between a line and its label, how far top labels sit below the edge, and how far in left labels start.
    private static final double LABEL_GAP_PX = 3;
    private static final double TOP_LABEL_DROP_PX = 14;
    private static final double LEFT_LABEL_INSET_PX = 60;
    // GARS cells are 30 minutes, quadrants 15 minutes and keypads 5 minutes, named with 5, 6 and 7 characters.
    private static final double GARS_CELL_DEG = 0.5;
    private static final double GARS_QUADRANT_DEG = 0.25;
    private static final double GARS_KEYPAD_DEG = 1 / 12.0;
    private static final int GARS_CELL_NAME_LENGTH = 5;
    private static final int GARS_QUADRANT_NAME_LENGTH = 6;
    private static final int GARS_KEYPAD_NAME_LENGTH = 7;
    // Screen width of a GARS cell from which quadrants, then keypads, are drawn and named.
    private static final double GARS_QUADRANTS_FROM_PX = 220;
    private static final double GARS_KEYPADS_FROM_PX = 900;

    // Labels already drawn with their outline, reused on every frame that shows them.
    private static final Map<LabelKey, BufferedImage> LABELS = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<LabelKey, BufferedImage> eldest) {
            return size() > MAX_LABELS;
        }
    };

    private Grids() {
    }

    /** What a drawn label depends on. */
    private record LabelKey(String text, int rgb, Font font, double scale) {
    }

    /** A label waiting to be drawn over the grid lines, with its baseline start. */
    private record Placed(String text, double x, double y) {
    }

    /** Visible area of the globe in degrees as south, north, west and east, with east possibly past 180. */
    record View(double south, double north, double west, double east, double metersPerPixel) {
    }

    /** Area of the globe the camera sees, sampled from a grid of screen pixels. */
    static Optional<View> view(Surface s) {
        var cam = s.camera();
        int w = cam.width();
        int h = cam.height();
        Optional<GeoPoint> center = cam.pickEllipsoid(w / 2.0, h / 2.0);
        double south = 90;
        double north = -90;
        double west = 360;
        double east = -360;
        boolean miss = false;
        double ref = center.map(GeoPoint::longitude).orElse(cam.state().longitude());
        for (int i = 0; i <= 10; i++) {
            for (int j = 0; j <= 10; j++) {
                Optional<GeoPoint> p = cam.pickEllipsoid(w * i / 10.0, h * j / 10.0);
                if (p.isEmpty()) {
                    miss = true;
                    continue;
                }
                double lon = ref + GeoPoint.normalizeLongitude(p.get().longitude() - ref);
                south = Math.min(south, p.get().latitude());
                north = Math.max(north, p.get().latitude());
                west = Math.min(west, lon);
                east = Math.max(east, lon);
            }
        }
        if (south > north) {
            return Optional.empty();
        }
        if (miss || north - south > 60) {
            // Sky in view or a wide area, so the whole facing side may show.
            south = -90;
            north = 90;
            west = ref - 180;
            east = ref + 180;
        } else {
            // Covers a pole when the view wraps around it.
            if (east - west > 300) {
                west = ref - 180;
                east = ref + 180;
            }
            double padLat = (north - south) * 0.1;
            double padLon = (east - west) * 0.1;
            south = Math.max(-90, south - padLat);
            north = Math.min(90, north + padLat);
            west -= padLon;
            east += padLon;
        }
        return Optional.of(new View(south, north, west, east, Math.max(cam.groundResolution(), 0.01)));
    }

    /** Draws lines of latitude and longitude, each labeled once along the top or left edge. */
    static void latLon(Graphics2D g, Surface s, View v) {
        double step = pick(v.metersPerPixel() * LAT_LON_SPACING_PX / METERS_PER_DEGREE_LAT);
        Color line = new Color(255, 255, 255, 170);
        BasicStroke stroke = new BasicStroke(1.2f);
        g.setFont(g.getFont().deriveFont(Font.BOLD, 11f));
        Path2D.Double lines = new Path2D.Double();
        List<Placed> labels = new ArrayList<>();
        for (double lon = Math.ceil(v.west() / step) * step; lon <= v.east(); lon += step) {
            double lo = lon;
            Point2D.Double top = trace(lines, s, (t, u) -> GeoPoint.of(v.south() + (v.north() - v.south()) * t, lo),
                (a, b) -> true, true);
            if (top != null) {
                labels.add(new Placed(degrees(lo, false, step), top.x + LABEL_GAP_PX, Math.max(top.y, 0) + TOP_LABEL_DROP_PX));
            }
        }
        for (double lat = Math.ceil(v.south() / step) * step; lat <= v.north(); lat += step) {
            double la = lat;
            Point2D.Double left = trace(lines, s, (t, u) -> GeoPoint.of(la, v.west() + (v.east() - v.west()) * t),
                (a, b) -> true, false);
            if (left != null) {
                labels.add(new Placed(degrees(la, true, step), Math.max(left.x, 0) + LEFT_LABEL_INSET_PX, left.y - LABEL_GAP_PX));
            }
        }
        stroke(g, lines, line, stroke);
        for (Placed l : labels) {
            label(g, l.text(), l.x(), l.y(), Color.WHITE);
        }
    }

    /** Draws GARS 30 minute cells, then quadrants and keypads as the view closes in, with cell names. */
    static void gars(Graphics2D g, Surface s, View v) {
        double cellPx = GARS_CELL_DEG * METERS_PER_DEGREE_LAT / v.metersPerPixel();
        if (cellPx < 25) {
            return;
        }
        Color line = new Color(255, 214, 0, 200);
        lines(g, s, v, GARS_CELL_DEG, GARS_CELL_DEG, line, 1.6f);
        if (cellPx > GARS_QUADRANTS_FROM_PX) {
            lines(g, s, v, GARS_QUADRANT_DEG, GARS_QUADRANT_DEG, new Color(255, 214, 0, 150), 1f);
        }
        if (cellPx > GARS_KEYPADS_FROM_PX) {
            lines(g, s, v, GARS_KEYPAD_DEG, GARS_KEYPAD_DEG, new Color(255, 214, 0, 110), 0.8f);
        }
        if (cellPx < 60) {
            return;
        }
        g.setFont(g.getFont().deriveFont(Font.BOLD, 12f));
        double labelStep = GARS_CELL_DEG;
        int len = GARS_CELL_NAME_LENGTH;
        if (cellPx > GARS_KEYPADS_FROM_PX) {
            labelStep = GARS_KEYPAD_DEG;
            len = GARS_KEYPAD_NAME_LENGTH;
        } else if (cellPx > GARS_QUADRANTS_FROM_PX) {
            labelStep = GARS_QUADRANT_DEG;
            len = GARS_QUADRANT_NAME_LENGTH;
        }
        for (double lat = Math.floor(v.south() / labelStep) * labelStep; lat < v.north(); lat += labelStep) {
            for (double lon = Math.floor(v.west() / labelStep) * labelStep; lon < v.east(); lon += labelStep) {
                double cLat = lat + labelStep / 2;
                double cLon = GeoPoint.normalizeLongitude(lon + labelStep / 2);
                String name = Gars.format(cLat, cLon).substring(0, len);
                s.project(GeoPoint.of(cLat, cLon)).ifPresent(p -> centered(g, name, p, new Color(255, 230, 90)));
            }
        }
    }

    /** Draws MGRS zone and band lines, then 100 km, 10 km and 1 km squares as the view closes in. */
    static void mgrs(Graphics2D g, Surface s, View v) {
        Color zoneLine = new Color(0, 229, 255, 210);
        double south = Math.max(v.south(), -80);
        double north = Math.min(v.north(), 84);
        if (south >= north) {
            return;
        }
        BasicStroke stroke = new BasicStroke(1.8f);
        Path2D.Double zones = new Path2D.Double();
        // Zone edges, with the Norway and Svalbard exceptions.
        for (double lon = Math.floor(v.west() / 6) * 6; lon <= v.east(); lon += 6) {
            double lo = lon;
            trace(zones, s, (t, u) -> GeoPoint.of(south + (north - south) * t, lo),
                (la, x) -> !hiddenZoneEdge(la, GeoPoint.normalizeLongitude(lo)), true);
        }
        for (double[] extra : new double[][] {{56, 64, 3}, {72, 84, 9}, {72, 84, 21}, {72, 84, 33}}) {
            double lo = extra[2];
            double a = Math.max(extra[0], south);
            double b = Math.min(extra[1], north);
            if (a < b) {
                trace(zones, s, (t, u) -> GeoPoint.of(a + (b - a) * t, lo), (la, x) -> true, true);
            }
        }
        for (double lat = -80; lat <= 84; lat = lat == 72 ? 84 : lat + 8) {
            if (lat < v.south() || lat > v.north()) {
                continue;
            }
            double la = lat;
            trace(zones, s, (t, u) -> GeoPoint.of(la, v.west() + (v.east() - v.west()) * t), (x, y) -> true, true);
        }
        stroke(g, zones, zoneLine, stroke);
        double zonePx = 6 * METERS_PER_DEGREE_LAT / v.metersPerPixel();
        g.setFont(g.getFont().deriveFont(Font.BOLD, 13f));
        if (zonePx > 60 && zonePx < 4000) {
            for (double lat = -76; lat < 84; lat += 8) {
                for (double lon = Math.floor(v.west() / 6) * 6 + 3; lon < v.east(); lon += 6) {
                    if (lat < v.south() || lat > v.north()) {
                        continue;
                    }
                    double cLon = GeoPoint.normalizeLongitude(lon);
                    String name = Mgrs.format(lat, cLon, 0);
                    String zoneBand = name.substring(0, name.indexOf(' '));
                    s.project(GeoPoint.of(lat, cLon)).ifPresent(p -> centered(g, zoneBand, p, new Color(0, 229, 255)));
                }
            }
        }
        double km100Px = 100_000 / v.metersPerPixel();
        if (km100Px < 50) {
            return;
        }
        squares(g, s, v, 100_000, new Color(0, 229, 255, 170), 1.3f, km100Px > 120);
        if (km100Px > 600) {
            squares(g, s, v, 10_000, new Color(0, 229, 255, 120), 1f, false);
        }
        if (km100Px > 6000) {
            squares(g, s, v, 1_000, new Color(0, 229, 255, 90), 0.8f, false);
        }
    }

    // Zone edge segments that the Norway and Svalbard exceptions remove.
    private static boolean hiddenZoneEdge(double lat, double lon) {
        if (lat >= 56 && lat < 64 && Math.abs(lon - 6) < 1e-9) {
            return true;
        }
        return lat >= 72 && (Math.abs(lon - 6) < 1e-9 || Math.abs(lon - 18) < 1e-9 || Math.abs(lon - 30) < 1e-9);
    }

    // Lines of constant easting and northing inside each visible UTM zone.
    private static void squares(Graphics2D g, Surface s, View v, double size, Color color, float width,
                                boolean labels) {
        double south = Math.max(v.south(), -80);
        double north = Math.min(v.north(), 84);
        BasicStroke stroke = new BasicStroke(width);
        Path2D.Double lines = new Path2D.Double();
        List<Placed> names = new ArrayList<>();
        for (double zw = Math.floor(v.west() / 6) * 6; zw < v.east(); zw += 6) {
            double west = Math.max(zw, v.west());
            double east = Math.min(zw + 6, v.east());
            int zone = Utm.zoneFor((south + north) / 2, GeoPoint.normalizeLongitude(zw + 3));
            double zoneWest = Utm.centralMeridian(zone) - 3;
            double[] e = {Double.MAX_VALUE, -Double.MAX_VALUE};
            double[] n = {Double.MAX_VALUE, -Double.MAX_VALUE};
            for (int i = 0; i <= 8; i++) {
                for (int j = 0; j <= 8; j++) {
                    Utm.Coordinate c = Utm.fromGeodetic(south + (north - south) * i / 8,
                        GeoPoint.normalizeLongitude(west + (east - west) * j / 8), zone);
                    double northing = c.north() ? c.northing() : c.northing() - 10_000_000;
                    e[0] = Math.min(e[0], c.easting());
                    e[1] = Math.max(e[1], c.easting());
                    n[0] = Math.min(n[0], northing);
                    n[1] = Math.max(n[1], northing);
                }
            }
            if ((e[1] - e[0]) / size > 400 || (n[1] - n[0]) / size > 400) {
                continue;
            }
            BiFunction<Double, Double, GeoPoint> at = (east1, north1) -> Utm.toGeodetic(new Utm.Coordinate(zone,
                north1 >= 0, east1, north1 >= 0 ? north1 : north1 + 10_000_000));
            double zw0 = GeoPoint.normalizeLongitude(zoneWest);
            BiFunction<Double, Double, Boolean> inside = (la, lo) -> {
                double d = GeoPoint.normalizeLongitude(lo - zw0);
                return d >= -1e-9 && d <= 6 + 1e-9 && la >= south && la <= north;
            };
            for (double x = Math.ceil(e[0] / size) * size; x <= e[1]; x += size) {
                double xx = x;
                trace(lines, s, (t, u) -> at.apply(xx, n[0] + (n[1] - n[0]) * t), inside, true);
            }
            for (double y = Math.ceil(n[0] / size) * size; y <= n[1]; y += size) {
                double yy = y;
                trace(lines, s, (t, u) -> at.apply(e[0] + (e[1] - e[0]) * t, yy), inside, true);
            }
            if (labels) {
                for (double x = Math.floor(e[0] / size) * size; x < e[1]; x += size) {
                    for (double y = Math.floor(n[0] / size) * size; y < n[1]; y += size) {
                        GeoPoint c = at.apply(x + size / 2, y + size / 2);
                        if (!inside.apply(c.latitude(), c.longitude())) {
                            continue;
                        }
                        String name = Mgrs.format(c.latitude(), c.longitude(), 0).replace(" ", "");
                        s.project(c).ifPresent(p -> names.add(new Placed(name, p.x, p.y)));
                    }
                }
            }
        }
        stroke(g, lines, color, stroke);
        g.setFont(g.getFont().deriveFont(Font.BOLD, 12f));
        for (Placed name : names) {
            centered(g, name.text(), new Point2D.Double(name.x(), name.y()), SQUARE_LABEL);
        }
    }

    // Draws parallels and meridians at the given spacing across the view.
    private static void lines(Graphics2D g, Surface s, View v, double latStep, double lonStep, Color color,
                              float width) {
        Path2D.Double lines = new Path2D.Double();
        for (double lon = Math.ceil(v.west() / lonStep) * lonStep; lon <= v.east(); lon += lonStep) {
            double lo = lon;
            trace(lines, s, (t, u) -> GeoPoint.of(v.south() + (v.north() - v.south()) * t, lo), (a, b) -> true, true);
        }
        for (double lat = Math.ceil(v.south() / latStep) * latStep; lat <= v.north(); lat += latStep) {
            double la = lat;
            trace(lines, s, (t, u) -> GeoPoint.of(la, v.west() + (v.east() - v.west()) * t), (a, b) -> true, true);
        }
        stroke(g, lines, color, new BasicStroke(width));
    }

    // Samples a curve into the path, keeping the parts that face the camera and pass the keep test, and returns its top or left end.
    private static Point2D.Double trace(Path2D.Double path, Surface s, BiFunction<Double, Double, GeoPoint> curve,
                                        BiFunction<Double, Double, Boolean> keep, boolean topmost) {
        Point2D.Double end = null;
        int w = s.camera().width();
        int h = s.camera().height();
        boolean down = false;
        for (int i = 0; i <= SAMPLES; i++) {
            GeoPoint p = curve.apply(i / (double) SAMPLES, 0.0);
            Optional<Point2D.Double> at = keep.apply(p.latitude(), p.longitude()) ? s.project(p) : Optional.empty();
            if (at.isEmpty()) {
                down = false;
                continue;
            }
            Point2D.Double q = at.get();
            boolean onScreen = q.x >= 0 && q.x <= w && q.y >= 0 && q.y <= h;
            if (onScreen && (end == null || (topmost ? q.y < end.y : q.x < end.x))) {
                end = q;
            }
            if (down) {
                path.lineTo(q.x, q.y);
            } else {
                path.moveTo(q.x, q.y);
                down = true;
            }
        }
        return end;
    }

    // Draws all lines of one style at once, casing first, since every separate draw rasterizes its whole bounding box.
    private static void stroke(Graphics2D g, Path2D.Double lines, Color color, BasicStroke stroke) {
        if (lines.getCurrentPoint() == null) {
            return;
        }
        g.setStroke(new BasicStroke(stroke.getLineWidth() + CASING_EXTRA_PX));
        g.setColor(CASING);
        g.draw(lines);
        g.setStroke(stroke);
        g.setColor(color);
        g.draw(lines);
    }

    // Grid spacing in degrees closest to the wanted one.
    private static double pick(double wanted) {
        for (double step : DEGREE_STEPS) {
            if (step <= wanted * 1.5) {
                return step;
            }
        }
        return DEGREE_STEPS[DEGREE_STEPS.length - 1];
    }

    // Degree label with minutes or seconds when the spacing needs them.
    private static String degrees(double value, boolean lat, double step) {
        double v = lat ? value : GeoPoint.normalizeLongitude(value);
        char hemi;
        if (lat) {
            hemi = v < 0 ? 'S' : 'N';
        } else {
            hemi = v < 0 ? 'W' : 'E';
        }
        double a = Math.abs(v);
        int d = (int) Math.floor(a + 1e-9);
        if (step >= 1) {
            return d + "°" + hemi;
        }
        double minutes = (a - d) * 60;
        if (step >= 1 / 60.0) {
            return String.format(Locale.ROOT, "%d°%02d'%c", d, Math.round(minutes), hemi);
        }
        int m = (int) Math.floor(minutes + 1e-9);
        return String.format(Locale.ROOT, "%d°%02d'%02d\"%c", d, m, Math.round((minutes - m) * 60), hemi);
    }

    private static void centered(Graphics2D g, String text, Point2D.Double p, Color color) {
        FontMetrics fm = g.getFontMetrics();
        label(g, text, p.x - fm.stringWidth(text) / 2.0, p.y + fm.getAscent() / 2.0 - 1, color);
    }

    // Text with a dark outline so it reads on any imagery, with its baseline starting at x and y.
    private static void label(Graphics2D g, String text, double x, double y, Color color) {
        double scale = g.getTransform().getScaleX();
        Font font = g.getFont();
        BufferedImage img = LABELS.computeIfAbsent(new LabelKey(text, color.getRGB(), font, scale), Grids::drawLabel);
        int ascent = g.getFontMetrics().getAscent();
        g.drawImage(img, (int) Math.round(x) - LABEL_PAD_PX, (int) Math.round(y) - ascent - LABEL_PAD_PX,
            (int) Math.ceil(img.getWidth() / scale), (int) Math.ceil(img.getHeight() / scale), null);
    }

    // Draws one label and its outline into an image at the screen's pixel scale.
    private static BufferedImage drawLabel(LabelKey key) {
        FontRenderContext frc = new FontRenderContext(AffineTransform.getScaleInstance(key.scale(), key.scale()), true, true);
        Rectangle2D bounds = key.font().getStringBounds(key.text(), frc);
        float ascent = key.font().getLineMetrics(key.text(), frc).getAscent();
        double width = bounds.getWidth() + 2 * LABEL_PAD_PX;
        double height = bounds.getHeight() + 2 * LABEL_PAD_PX;
        BufferedImage img = new BufferedImage((int) Math.ceil(width * key.scale()), (int) Math.ceil(height * key.scale()),
            BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.scale(key.scale(), key.scale());
        Shape outline = key.font().createGlyphVector(g.getFontRenderContext(), key.text())
            .getOutline(LABEL_PAD_PX, LABEL_PAD_PX + ascent);
        g.setStroke(new BasicStroke(OUTLINE_WIDTH_PX, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(OUTLINE);
        g.draw(outline);
        g.setColor(new Color(key.rgb(), true));
        g.fill(outline);
        g.dispose();
        return img;
    }
}
