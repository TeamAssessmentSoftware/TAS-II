package sa.core.geo;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** The Web Mercator map tiles that an area, or a path of some width, touches at each zoom level. */
public final class TileCover {

    /** Hears each tile found, and returns false to stop the walk. */
    public interface Visitor {
        boolean visit(int x, int y);
    }

    private static final double RADIUS = 6378137.0;
    private static final double HALF = Math.PI * RADIUS;
    private static final double MAX_LAT = 85.0511287798066;
    private static final int MAX_ZOOM = 24;

    // Vertices in Web Mercator meters, with longitudes carried on past the date line instead of wrapping.
    private final double[] xs;
    private final double[] ys;
    // How far each path segment reaches to either side in Mercator meters, or null for an area.
    private final double[] reach;
    private final double minX;
    private final double minY;
    private final double maxX;
    private final double maxY;

    private TileCover(double[] xs, double[] ys, double[] reach) {
        this.xs = xs;
        this.ys = ys;
        this.reach = reach;
        double far = 0;
        if (reach != null) {
            for (double r : reach) {
                far = Math.max(far, r);
            }
        }
        double x0 = Double.MAX_VALUE;
        double y0 = Double.MAX_VALUE;
        double x1 = -Double.MAX_VALUE;
        double y1 = -Double.MAX_VALUE;
        for (int i = 0; i < xs.length; i++) {
            x0 = Math.min(x0, xs[i]);
            x1 = Math.max(x1, xs[i]);
            y0 = Math.min(y0, ys[i]);
            y1 = Math.max(y1, ys[i]);
        }
        minX = x0 - far;
        maxX = x1 + far;
        minY = Math.max(-HALF, y0 - far);
        maxY = Math.min(HALF, y1 + far);
    }

    /** The tiles a closed area touches, given its corners in order around it. */
    public static TileCover area(List<GeoPoint> ring) {
        List<GeoPoint> pts = new ArrayList<>(ring);
        if (pts.size() > 1 && pts.get(0).latitude() == pts.get(pts.size() - 1).latitude()
            && pts.get(0).longitude() == pts.get(pts.size() - 1).longitude()) {
            pts.remove(pts.size() - 1);
        }
        if (pts.size() < 3) {
            throw new IllegalArgumentException("an area needs at least three corners");
        }
        double[][] m = project(pts);
        double closing = GeoPoint.normalizeLongitude(pts.get(0).longitude() - pts.get(pts.size() - 1).longitude());
        double turn = Math.toDegrees((m[0][pts.size() - 1] - m[0][0]) / RADIUS) + closing;
        if (Math.abs(turn) > 180) {
            throw new IllegalArgumentException("an area around a pole cannot be shown on Web Mercator tiles");
        }
        return new TileCover(m[0], m[1], null);
    }

    /** The tiles within half a width of a path on either side, given its points in order. */
    public static TileCover path(List<GeoPoint> line, double widthMeters) {
        if (line.size() < 2) {
            throw new IllegalArgumentException("a path needs at least two points");
        }
        if (!(widthMeters > 0) || Double.isInfinite(widthMeters)) {
            throw new IllegalArgumentException("a path needs a width above zero");
        }
        double[][] m = project(line);
        double[] reach = new double[line.size() - 1];
        for (int i = 0; i < reach.length; i++) {
            double lat = latitude((m[1][i] + m[1][i + 1]) / 2);
            reach[i] = widthMeters / 2 / Math.cos(Math.toRadians(lat));
        }
        return new TileCover(m[0], m[1], reach);
    }

    /** West, south, east and north of the covered ground in degrees, with east past 180 across the date line. */
    public double[] bounds() {
        return new double[] {Math.toDegrees(minX / RADIUS), latitude(minY), Math.toDegrees(maxX / RADIUS),
            latitude(maxY)};
    }

    /** How many tiles the cover touches at a zoom level. */
    public long count(int z) {
        long[] total = {0};
        rows(z, (row, ranges, n) -> {
            for (long[] r : ranges) {
                total[0] += r[1] - r[0] + 1;
            }
            return true;
        });
        return total[0];
    }

    /** Calls back with each touched tile at a zoom level, row by row from the north, and says whether it finished. */
    public boolean forEach(int z, Visitor visitor) {
        return rows(z, (row, ranges, n) -> {
            for (long[] r : ranges) {
                for (long c = r[0]; c <= r[1]; c++) {
                    if (!visitor.visit((int) Math.floorMod(c, n), (int) row)) {
                        return false;
                    }
                }
            }
            return true;
        });
    }

    // Hears the sorted column ranges one row touches, and returns false to stop.
    private interface Row {
        boolean visit(long row, List<long[]> ranges, long n);
    }

    // Walks the rows the cover reaches at a zoom level with the column ranges each one touches.
    private boolean rows(int z, Row each) {
        if (z < 0 || z > MAX_ZOOM) {
            throw new IllegalArgumentException("zoom " + z + " is outside 0 to " + MAX_ZOOM);
        }
        long n = 1L << z;
        double size = 2 * HALF / n;
        long row0 = Math.max(0, (long) Math.ceil((HALF - maxY) / size) - 1);
        long row1 = Math.min(n - 1, (long) Math.floor((HALF - minY) / size));
        long col0 = (long) Math.ceil((minX + HALF) / size) - 1;
        long col1 = Math.min((long) Math.floor((maxX + HALF) / size), col0 + n - 1);
        for (long row = row0; row <= row1; row++) {
            double top = HALF - row * size;
            double bottom = top - size;
            List<long[]> ranges = merge(reach == null ? areaColumns(bottom, top, size, col0, col1)
                : pathColumns(bottom, top, size, col0, col1));
            if (!ranges.isEmpty() && !each.visit(row, ranges, n)) {
                return false;
            }
        }
        return true;
    }

    // Sorts column ranges and joins those that overlap or meet.
    private static List<long[]> merge(List<long[]> ranges) {
        ranges.sort((a, b) -> Long.compare(a[0], b[0]));
        List<long[]> out = new ArrayList<>();
        for (long[] r : ranges) {
            if (r[0] > r[1]) {
                continue;
            }
            long[] last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && r[0] <= last[1] + 1) {
                last[1] = Math.max(last[1], r[1]);
            } else {
                out.add(new long[] {r[0], r[1]});
            }
        }
        return out;
    }

    // Column ranges in one row band that a closed area touches, from its edges in the band and its inside along the band's middle.
    private List<long[]> areaColumns(double bottom, double top, double size, long col0, long col1) {
        List<double[]> spans = new ArrayList<>();
        int n = xs.length;
        double middle = (bottom + top) / 2;
        List<double[]> crossings = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double[] part = clipToBand(xs[i], ys[i], xs[j], ys[j], bottom, top);
            if (part != null) {
                spans.add(new double[] {Math.min(part[0], part[2]), Math.max(part[0], part[2])});
            }
            if ((ys[i] > middle) != (ys[j] > middle)) {
                double t = (middle - ys[i]) / (ys[j] - ys[i]);
                crossings.add(new double[] {xs[i] + t * (xs[j] - xs[i]), ys[j] > ys[i] ? 1 : -1});
            }
        }
        crossings.sort((a, b) -> Double.compare(a[0], b[0]));
        int winding = 0;
        double start = 0;
        for (double[] c : crossings) {
            int before = winding;
            winding += (int) c[1];
            if (before == 0 && winding != 0) {
                start = c[0];
            } else if (before != 0 && winding == 0) {
                spans.add(new double[] {start, c[0]});
            }
        }
        List<long[]> out = new ArrayList<>();
        for (double[] sp : spans) {
            out.add(new long[] {Math.max(col0, (long) Math.ceil((sp[0] + HALF) / size) - 1),
                Math.min(col1, (long) Math.floor((sp[1] + HALF) / size))});
        }
        return out;
    }

    // Column ranges in one row band within each path segment's reach.
    private List<long[]> pathColumns(double bottom, double top, double size, long col0, long col1) {
        TreeSet<Long> hit = new TreeSet<>();
        for (int i = 0; i < reach.length; i++) {
            double r = reach[i];
            double[] part = clipToBand(xs[i], ys[i], xs[i + 1], ys[i + 1], bottom - r, top + r);
            if (part == null) {
                continue;
            }
            long first = Math.max(col0, (long) Math.ceil((Math.min(part[0], part[2]) - r + HALF) / size) - 1);
            long last = Math.min(col1, (long) Math.floor((Math.max(part[0], part[2]) + r + HALF) / size));
            for (long c = first; c <= last; c++) {
                if (!hit.contains(c)) {
                    double left = c * size - HALF;
                    if (distance(xs[i], ys[i], xs[i + 1], ys[i + 1], left, bottom, left + size, top) <= r) {
                        hit.add(c);
                    }
                }
            }
        }
        List<long[]> out = new ArrayList<>();
        for (long c : hit) {
            out.add(new long[] {c, c});
        }
        return out;
    }

    // The part of a segment inside a closed band of y values, as x0, y0, x1, y1, or null when it misses the band.
    private static double[] clipToBand(double ax, double ay, double bx, double by, double bottom, double top) {
        if (Math.max(ay, by) < bottom || Math.min(ay, by) > top) {
            return null;
        }
        if (ay == by) {
            return new double[] {ax, ay, bx, by};
        }
        double t0 = (bottom - ay) / (by - ay);
        double t1 = (top - ay) / (by - ay);
        double lo = Math.max(0, Math.min(t0, t1));
        double hi = Math.min(1, Math.max(t0, t1));
        return new double[] {ax + lo * (bx - ax), ay + lo * (by - ay), ax + hi * (bx - ax), ay + hi * (by - ay)};
    }

    // The shortest distance between a segment and a closed rectangle, zero where they meet.
    static double distance(double ax, double ay, double bx, double by, double x0, double y0, double x1, double y1) {
        if (meets(ax, ay, bx, by, x0, y0, x1, y1)) {
            return 0;
        }
        double d = Math.min(toRectangle(ax, ay, x0, y0, x1, y1), toRectangle(bx, by, x0, y0, x1, y1));
        d = Math.min(d, toSegment(x0, y0, ax, ay, bx, by));
        d = Math.min(d, toSegment(x1, y0, ax, ay, bx, by));
        d = Math.min(d, toSegment(x0, y1, ax, ay, bx, by));
        return Math.min(d, toSegment(x1, y1, ax, ay, bx, by));
    }

    // Whether any part of a segment lies in a closed rectangle, by clipping it to each side in turn.
    private static boolean meets(double ax, double ay, double bx, double by, double x0, double y0, double x1, double y1) {
        double lo = 0;
        double hi = 1;
        double dx = bx - ax;
        double dy = by - ay;
        double[][] sides = {{-dx, ax - x0}, {dx, x1 - ax}, {-dy, ay - y0}, {dy, y1 - ay}};
        for (double[] s : sides) {
            if (s[0] == 0) {
                if (s[1] < 0) {
                    return false;
                }
            } else {
                double t = s[1] / s[0];
                if (s[0] < 0) {
                    lo = Math.max(lo, t);
                } else {
                    hi = Math.min(hi, t);
                }
                if (lo > hi) {
                    return false;
                }
            }
        }
        return true;
    }

    private static double toRectangle(double px, double py, double x0, double y0, double x1, double y1) {
        double dx = Math.max(Math.max(x0 - px, 0), px - x1);
        double dy = Math.max(Math.max(y0 - py, 0), py - y1);
        return Math.hypot(dx, dy);
    }

    private static double toSegment(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len = dx * dx + dy * dy;
        double t = len == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / len));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    // Web Mercator meters for each point, continuing longitudes across the date line from one point to the next.
    private static double[][] project(List<GeoPoint> pts) {
        double[] x = new double[pts.size()];
        double[] y = new double[pts.size()];
        double lon = pts.get(0).longitude();
        for (int i = 0; i < pts.size(); i++) {
            if (i > 0) {
                lon += GeoPoint.normalizeLongitude(pts.get(i).longitude() - pts.get(i - 1).longitude());
            }
            double lat = Math.max(-MAX_LAT, Math.min(MAX_LAT, pts.get(i).latitude()));
            x[i] = Math.toRadians(lon) * RADIUS;
            y[i] = Math.log(Math.tan(Math.PI / 4 + Math.toRadians(lat) / 2)) * RADIUS;
        }
        return new double[][] {x, y};
    }

    private static double latitude(double y) {
        return Math.toDegrees(2 * Math.atan(Math.exp(y / RADIUS)) - Math.PI / 2);
    }
}
