package sa.core.geo;

/** A plane-to-plane projective transform fixed by four point pairs, as used to pin a picture's corners to the map. */
public final class Homography {

    // The 3 by 3 matrix in row order, scaled so the last entry is 1 where it can be.
    private final double[] m;

    private Homography(double[] m) {
        this.m = m;
    }

    /** The transform taking each of four source points to its destination, given as x0, y0 through x3, y3. */
    public static Homography fromQuads(double[] src, double[] dst) {
        if (src.length != 8 || dst.length != 8) {
            throw new IllegalArgumentException("four points each are needed");
        }
        double[][] a = new double[8][9];
        for (int i = 0; i < 4; i++) {
            double x = src[2 * i];
            double y = src[2 * i + 1];
            double u = dst[2 * i];
            double v = dst[2 * i + 1];
            a[2 * i] = new double[] {x, y, 1, 0, 0, 0, -x * u, -y * u, u};
            a[2 * i + 1] = new double[] {0, 0, 0, x, y, 1, -x * v, -y * v, v};
        }
        double[] h = solve(a);
        return new Homography(new double[] {h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7], 1});
    }

    /** Where a point goes, as x and y. */
    public double[] map(double x, double y) {
        double w = m[6] * x + m[7] * y + m[8];
        return new double[] {(m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w};
    }

    /** The homogeneous scale at a point, whose sign tells which side of the vanishing line the point is on. */
    public double scale(double x, double y) {
        return m[6] * x + m[7] * y + m[8];
    }

    /** How far the mapped point moves for a unit step in x or in y from a point, whichever is farther. */
    public double stretch(double x, double y) {
        double w = scale(x, y);
        double u = (m[0] * x + m[1] * y + m[2]) / w;
        double v = (m[3] * x + m[4] * y + m[5]) / w;
        return Math.max(Math.hypot(m[0] - m[6] * u, m[3] - m[6] * v), Math.hypot(m[1] - m[7] * u, m[4] - m[7] * v))
            / Math.abs(w);
    }

    /** The transform that undoes this one. */
    public Homography inverse() {
        double a = m[0];
        double b = m[1];
        double c = m[2];
        double d = m[3];
        double e = m[4];
        double f = m[5];
        double g = m[6];
        double h = m[7];
        double i = m[8];
        double[] inv = {e * i - f * h, c * h - b * i, b * f - c * e, f * g - d * i, a * i - c * g, c * d - a * f,
            d * h - e * g, b * g - a * h, a * e - b * d};
        double det = a * inv[0] + b * inv[3] + c * inv[6];
        if (Math.abs(det) < 1e-300) {
            throw new IllegalStateException("the transform cannot be undone");
        }
        double s = Math.abs(inv[8]) > 1e-12 * Math.abs(det) ? inv[8] : det;
        for (int k = 0; k < 9; k++) {
            inv[k] /= s;
        }
        return new Homography(inv);
    }

    /** The matrix entries in row order. */
    public double[] matrix() {
        return m.clone();
    }

    // Solves an 8 by 8 system given as rows with the right side last, by elimination with partial pivoting.
    private static double[] solve(double[][] a) {
        int n = 8;
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int r = col + 1; r < n; r++) {
                if (Math.abs(a[r][col]) > Math.abs(a[pivot][col])) {
                    pivot = r;
                }
            }
            if (Math.abs(a[pivot][col]) < 1e-12) {
                throw new IllegalArgumentException("three of the points are in a line");
            }
            double[] t = a[col];
            a[col] = a[pivot];
            a[pivot] = t;
            for (int r = col + 1; r < n; r++) {
                double k = a[r][col] / a[col][col];
                for (int c = col; c <= n; c++) {
                    a[r][c] -= k * a[col][c];
                }
            }
        }
        double[] x = new double[n];
        for (int r = n - 1; r >= 0; r--) {
            double s = a[r][n];
            for (int c = r + 1; c < n; c++) {
                s -= a[r][c] * x[c];
            }
            x[r] = s / a[r][r];
        }
        return x;
    }
}
