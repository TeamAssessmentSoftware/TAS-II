package sa.core.geo;

/** Heat map colors, viewsheds and contour lines worked out on a grid of ground heights. */
public final class TerrainAnalysis {

    /** Heights in meters on an equal-angle grid, row 0 at the north edge, with NaN where unknown. */
    public record Grid(double west, double south, double east, double north, int width, int height, float[] meters) {
        public Grid {
            if (width < 2 || height < 2 || meters.length != width * height) {
                throw new IllegalArgumentException("A grid needs at least 2 by 2 heights");
            }
        }

        public double latitudeOf(int row) {
            return north - (row + 0.5) * (north - south) / height;
        }

        public double longitudeOf(int col) {
            return west + (col + 0.5) * (east - west) / width;
        }

        public float at(int col, int row) {
            return meters[row * width + col];
        }
    }

    /** Viewshed cell seen from the observer. */
    public static final byte SEEN = 1;
    /** Viewshed cell hidden by the ground. */
    public static final byte HIDDEN = 0;
    /** Viewshed cell outside the radius or without a height. */
    public static final byte OUTSIDE = -1;

    private TerrainAnalysis() {
    }

    /** Lowest and highest known heights, or NaN for both when none are known. */
    public static double[] range(Grid g) {
        double lo = Double.POSITIVE_INFINITY;
        double hi = Double.NEGATIVE_INFINITY;
        for (float v : g.meters()) {
            if (!Float.isNaN(v)) {
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
        }
        return lo > hi ? new double[] {Double.NaN, Double.NaN} : new double[] {lo, hi};
    }

    /** Colors each height from blue at the lowest to red at the highest as ARGB, clear where unknown. */
    public static int[] heatMap(Grid g, float intensity, float saturation, float value) {
        double[] r = range(g);
        int[] out = new int[g.meters().length];
        int alpha = Math.round(clamp(intensity) * 255) << 24;
        for (int i = 0; i < out.length; i++) {
            float h = g.meters()[i];
            if (Float.isNaN(h) || Double.isNaN(r[0])) {
                continue;
            }
            double t = r[1] > r[0] ? (h - r[0]) / (r[1] - r[0]) : 0.5;
            out[i] = alpha | hsb((1 - t) * 240, clamp(saturation), clamp(value));
        }
        return out;
    }

    /** Marks each cell within a radius as seen, hidden or outside, from an observer standing a height above the ground. */
    public static byte[] viewshed(Grid g, GeoPoint observer, double observerHeight, double radiusMeters) {
        int ox = colOf(g, observer.longitude());
        int oy = rowOf(g, observer.latitude());
        float ground = g.at(ox, oy);
        double eye = (Float.isNaN(ground) ? 0 : ground) + observerHeight;
        double mPerDegLat = 111_320;
        double mPerDegLon = 111_320 * Math.cos(Math.toRadians(observer.latitude()));
        double cellX = (g.east() - g.west()) / g.width() * mPerDegLon;
        double cellY = (g.north() - g.south()) / g.height() * mPerDegLat;
        byte[] out = new byte[g.meters().length];
        for (int row = 0; row < g.height(); row++) {
            for (int col = 0; col < g.width(); col++) {
                int i = row * g.width() + col;
                double dist = Math.hypot((col - ox) * cellX, (row - oy) * cellY);
                float target = g.at(col, row);
                if (dist > radiusMeters || Float.isNaN(target)) {
                    out[i] = OUTSIDE;
                    continue;
                }
                if (dist < 1e-6) {
                    out[i] = SEEN;
                    continue;
                }
                double targetSlope = (target - eye) / dist;
                int steps = Math.max(Math.abs(col - ox), Math.abs(row - oy));
                boolean seen = true;
                for (int s = 1; s < steps; s++) {
                    double f = (double) s / steps;
                    float h = g.at((int) Math.round(ox + (col - ox) * f), (int) Math.round(oy + (row - oy) * f));
                    if (!Float.isNaN(h) && (h - eye) / (dist * f) > targetSlope) {
                        seen = false;
                        break;
                    }
                }
                out[i] = seen ? SEEN : HIDDEN;
            }
        }
        return out;
    }

    /** Marks cells where a contour at a multiple of the interval passes between them and a neighbor. */
    public static boolean[] contours(Grid g, double interval) {
        if (interval <= 0) {
            throw new IllegalArgumentException("The contour interval must be above zero");
        }
        boolean[] out = new boolean[g.meters().length];
        for (int row = 0; row < g.height(); row++) {
            for (int col = 0; col < g.width(); col++) {
                float h = g.at(col, row);
                if (Float.isNaN(h)) {
                    continue;
                }
                long band = (long) Math.floor(h / interval);
                if (col + 1 < g.width() && crosses(band, g.at(col + 1, row), interval)
                    || row + 1 < g.height() && crosses(band, g.at(col, row + 1), interval)) {
                    out[row * g.width() + col] = true;
                }
            }
        }
        return out;
    }

    private static boolean crosses(long band, float other, double interval) {
        return !Float.isNaN(other) && (long) Math.floor(other / interval) != band;
    }

    private static int colOf(Grid g, double lon) {
        int c = (int) Math.floor((lon - g.west()) / (g.east() - g.west()) * g.width());
        return Math.max(0, Math.min(g.width() - 1, c));
    }

    private static int rowOf(Grid g, double lat) {
        int r = (int) Math.floor((g.north() - lat) / (g.north() - g.south()) * g.height());
        return Math.max(0, Math.min(g.height() - 1, r));
    }

    // Converts a hue in degrees with saturation and value to RGB.
    private static int hsb(double hueDeg, float s, float v) {
        double c = v * s;
        double hp = (hueDeg % 360) / 60;
        double x = c * (1 - Math.abs(hp % 2 - 1));
        double r = 0;
        double gr = 0;
        double b = 0;
        if (hp < 1) {
            r = c;
            gr = x;
        } else if (hp < 2) {
            r = x;
            gr = c;
        } else if (hp < 3) {
            gr = c;
            b = x;
        } else if (hp < 4) {
            gr = x;
            b = c;
        } else if (hp < 5) {
            r = x;
            b = c;
        } else {
            r = c;
            b = x;
        }
        double m = v - c;
        return (int) Math.round((r + m) * 255) << 16 | (int) Math.round((gr + m) * 255) << 8 | (int) Math.round((b + m) * 255);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
