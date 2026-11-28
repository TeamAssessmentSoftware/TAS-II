package sa.app.maps;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import sa.core.geo.Ecef;

/**
 * Builds one terrain tile in Cesium's quantized-mesh format from heights on a grid. TerrainServer sends these
 * to Cesium Native, so the globe has 3D terrain without a Cesium ion key.
 */
final class QuantizedMesh {

    /** Height in metres at a latitude and longitude, or NaN where it is not known. */
    interface Heights {
        double at(double lat, double lon);
    }

    private static final double A = 6378137.0;
    private static final double B = 6356752.314245179;
    private static final int MAX = 32767;

    private QuantizedMesh() {
    }

    /** A tile covering the given box, sampled on an n by n grid. Unknown heights count as sea level. */
    static byte[] encode(double west, double south, double east, double north, int n, Heights heights) {
        int count = n * n;
        double[] h = new double[count];
        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < n; j++) {
            double lat = south + (north - south) * j / (n - 1);
            for (int i = 0; i < n; i++) {
                double v = heights.at(lat, west + (east - west) * i / (n - 1));
                v = Double.isNaN(v) ? 0 : v;
                h[j * n + i] = v;
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
        }
        // a flat tile still needs a height range to quantize into
        if (max - min < 0.01) {
            max = min + 0.01;
        }

        // two triangles per grid cell, then vertices numbered in the order they are first used, which the
        // format's index encoding needs
        int[] tri = new int[(n - 1) * (n - 1) * 6];
        int k = 0;
        for (int j = 0; j < n - 1; j++) {
            for (int i = 0; i < n - 1; i++) {
                int a = j * n + i;
                int c = a + n;
                tri[k++] = a;
                tri[k++] = a + 1;
                tri[k++] = c;
                tri[k++] = a + 1;
                tri[k++] = c + 1;
                tri[k++] = c;
            }
        }
        int[] number = new int[count];
        java.util.Arrays.fill(number, -1);
        int[] grid = new int[count];
        int next = 0;
        for (int t : tri) {
            if (number[t] < 0) {
                number[t] = next;
                grid[next++] = t;
            }
        }

        double[][] ecef = new double[count][];
        for (int g = 0; g < count; g++) {
            ecef[g] = Ecef.fromGeodetic(south + (north - south) * (g / n) / (n - 1),
                west + (east - west) * (g % n) / (n - 1), h[g]);
        }
        double[] centre = Ecef.fromGeodetic((south + north) / 2, (west + east) / 2, (min + max) / 2);
        double radius = 0;
        for (double[] p : ecef) {
            radius = Math.max(radius, Math.sqrt(sq(p[0] - centre[0]) + sq(p[1] - centre[1]) + sq(p[2] - centre[2])));
        }
        double[] horizon = horizonPoint(centre, ecef);

        boolean wide = count > 65536;
        ByteBuffer out = ByteBuffer.allocate(88 + 4 + count * 6 + 8 + tri.length * (wide ? 4 : 2) + 16 + 4 * n * (wide ? 4 : 2))
            .order(ByteOrder.LITTLE_ENDIAN);
        out.putDouble(centre[0]).putDouble(centre[1]).putDouble(centre[2]);
        out.putFloat((float) min).putFloat((float) max);
        out.putDouble(centre[0]).putDouble(centre[1]).putDouble(centre[2]).putDouble(radius);
        out.putDouble(horizon[0]).putDouble(horizon[1]).putDouble(horizon[2]);

        // vertices: u, v and height each as zig-zag deltas from the one before
        out.putInt(count);
        int[] u = new int[count];
        int[] v = new int[count];
        int[] q = new int[count];
        for (int idx = 0; idx < count; idx++) {
            int g = grid[idx];
            u[idx] = (int) Math.round((double) (g % n) * MAX / (n - 1));
            v[idx] = (int) Math.round((double) (g / n) * MAX / (n - 1));
            q[idx] = (int) Math.round((h[g] - min) / (max - min) * MAX);
        }
        for (int[] values : new int[][] {u, v, q}) {
            int prev = 0;
            for (int value : values) {
                int d = value - prev;
                out.putShort((short) ((d << 1) ^ (d >> 31)));
                prev = value;
            }
        }

        if (wide) {
            while (out.position() % 4 != 0) {
                out.put((byte) 0);
            }
        }
        out.putInt(tri.length / 3);
        int highest = 0;
        for (int t : tri) {
            int code = highest - number[t];
            putIndex(out, code, wide);
            if (code == 0) {
                highest++;
            }
        }

        // the four edges, each in order along the edge, for the skirts Cesium hangs under tile seams
        putEdge(out, n, number, wide, (i, j) -> i == 0, Comparator.comparingInt(g -> g / n));
        putEdge(out, n, number, wide, (i, j) -> j == 0, Comparator.comparingInt(g -> g % n));
        putEdge(out, n, number, wide, (i, j) -> i == n - 1, Comparator.comparingInt(g -> g / n));
        putEdge(out, n, number, wide, (i, j) -> j == n - 1, Comparator.comparingInt(g -> g % n));
        return java.util.Arrays.copyOf(out.array(), out.position());
    }

    private interface OnEdge {
        boolean test(int i, int j);
    }

    private static void putEdge(ByteBuffer out, int n, int[] number, boolean wide, OnEdge on, Comparator<Integer> order) {
        List<Integer> edge = new ArrayList<>();
        for (int g = 0; g < n * n; g++) {
            if (on.test(g % n, g / n)) {
                edge.add(g);
            }
        }
        edge.sort(order);
        out.putInt(edge.size());
        for (int g : edge) {
            putIndex(out, number[g], wide);
        }
    }

    private static void putIndex(ByteBuffer out, int value, boolean wide) {
        if (wide) {
            out.putInt(value);
        } else {
            out.putShort((short) value);
        }
    }

    // The point, in ellipsoid-scaled space, beyond which the whole tile is hidden behind the Earth: the
    // largest such distance along the centre's direction over all vertices, as Cesium's occluder computes it
    private static double[] horizonPoint(double[] centre, double[][] points) {
        double[] dir = unit(new double[] {centre[0] / A, centre[1] / A, centre[2] / B});
        double best = 0;
        for (double[] p : points) {
            double[] s = {p[0] / A, p[1] / A, p[2] / B};
            double magSq = Math.max(1.0, s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
            double mag = Math.sqrt(magSq);
            double[] d = unit(s);
            double cosAlpha = d[0] * dir[0] + d[1] * dir[1] + d[2] * dir[2];
            double[] cr = {d[1] * dir[2] - d[2] * dir[1], d[2] * dir[0] - d[0] * dir[2], d[0] * dir[1] - d[1] * dir[0]};
            double sinAlpha = Math.sqrt(cr[0] * cr[0] + cr[1] * cr[1] + cr[2] * cr[2]);
            double cosBeta = 1 / mag;
            double sinBeta = Math.sqrt(magSq - 1) * cosBeta;
            double denom = cosAlpha * cosBeta - sinAlpha * sinBeta;
            if (denom > 0) {
                best = Math.max(best, 1 / denom);
            }
        }
        return new double[] {dir[0] * best, dir[1] * best, dir[2] * best};
    }

    private static double[] unit(double[] v) {
        double len = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        return new double[] {v[0] / len, v[1] / len, v[2] / len};
    }

    private static double sq(double v) {
        return v * v;
    }
}
