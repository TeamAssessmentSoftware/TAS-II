package sa.core.geo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;

/** The World Magnetic Model, which gives the magnetic field and declination anywhere on Earth. */
public final class MagneticModel {

    /** North, east and down field components in nanotesla. */
    public record Field(double north, double east, double down) {

        /** Declination in degrees, positive when magnetic north lies east of true north. */
        public double declination() {
            return Math.toDegrees(Math.atan2(east, north));
        }

        public double inclination() {
            return Math.toDegrees(Math.atan2(down, Math.hypot(north, east)));
        }
    }

    private static final double WGS84_A = 6378.137;
    private static final double WGS84_F = 1 / 298.257223563;
    private static final double REFERENCE_RADIUS = 6371.2;
    private static volatile MagneticModel current;

    private final double epoch;
    private final int degree;
    private final double[][] g;
    private final double[][] h;
    private final double[][] gDot;
    private final double[][] hDot;

    private MagneticModel(double epoch, int degree, double[][] g, double[][] h, double[][] gDot, double[][] hDot) {
        this.epoch = epoch;
        this.degree = degree;
        this.g = g;
        this.h = h;
        this.gDot = gDot;
        this.hDot = hDot;
    }

    /** The WMM2025 model shipped with the app. */
    public static MagneticModel wmm2025() {
        MagneticModel m = current;
        if (m == null) {
            try (InputStream in = MagneticModel.class.getResourceAsStream("WMM2025.COF")) {
                if (in == null) {
                    throw new IllegalStateException("WMM2025.COF is missing");
                }
                m = parse(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            current = m;
        }
        return m;
    }

    /** Reads a coefficient file in the NOAA COF layout. */
    public static MagneticModel parse(InputStream in) throws IOException {
        int max = 12;
        double[][] g = new double[max + 1][max + 1];
        double[][] h = new double[max + 1][max + 1];
        double[][] gd = new double[max + 1][max + 1];
        double[][] hd = new double[max + 1][max + 1];
        double epoch = Double.NaN;
        int degree = 0;
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
        for (String line; (line = r.readLine()) != null;) {
            String[] f = line.trim().split("\\s+");
            if (f.length == 0 || f[0].isEmpty() || f[0].startsWith("9999")) {
                continue;
            }
            if (Double.isNaN(epoch)) {
                epoch = Double.parseDouble(f[0]);
                continue;
            }
            if (f.length < 6) {
                continue;
            }
            int n = Integer.parseInt(f[0]);
            int m = Integer.parseInt(f[1]);
            if (n > max || m > n) {
                continue;
            }
            g[n][m] = Double.parseDouble(f[2]);
            h[n][m] = Double.parseDouble(f[3]);
            gd[n][m] = Double.parseDouble(f[4]);
            hd[n][m] = Double.parseDouble(f[5]);
            degree = Math.max(degree, n);
        }
        if (Double.isNaN(epoch) || degree == 0) {
            throw new IOException("not a magnetic model coefficient file");
        }
        return new MagneticModel(epoch, degree, g, h, gd, hd);
    }

    /** The year the coefficients are for. */
    public double epoch() {
        return epoch;
    }

    /** Today as a decimal year. */
    public static double decimalYear(LocalDate d) {
        return d.getYear() + (d.getDayOfYear() - 1) / (double) d.lengthOfYear();
    }

    /** Declination in degrees at a place today, positive east. */
    public static double declination(double latitude, double longitude) {
        return wmm2025().field(latitude, longitude, 0, decimalYear(LocalDate.now(ZoneOffset.UTC))).declination();
    }

    /** The field at a geodetic latitude and longitude in degrees, a height in km above the ellipsoid and a decimal year. */
    public Field field(double latitude, double longitude, double heightKm, double year) {
        double lat = Math.toRadians(latitude);
        double lon = Math.toRadians(longitude);
        double e2 = WGS84_F * (2 - WGS84_F);
        double sinLat = Math.sin(lat);
        double rc = WGS84_A / Math.sqrt(1 - e2 * sinLat * sinLat);
        double p = (rc + heightKm) * Math.cos(lat);
        double z = (rc * (1 - e2) + heightKm) * sinLat;
        double r = Math.hypot(p, z);
        double latC = Math.asin(z / r);
        double x = Math.sin(latC);
        double s = Math.max(Math.cos(latC), 1e-12);
        double t = year - epoch;

        double[][] pnm = new double[degree + 1][degree + 1];
        double[][] dp = new double[degree + 1][degree + 1];
        pnm[0][0] = 1;
        for (int n = 1; n <= degree; n++) {
            if (n == 1) {
                pnm[1][1] = s;
                dp[1][1] = x;
            } else {
                double k = Math.sqrt((2.0 * n - 1) / (2.0 * n));
                pnm[n][n] = k * s * pnm[n - 1][n - 1];
                dp[n][n] = k * (x * pnm[n - 1][n - 1] + s * dp[n - 1][n - 1]);
            }
            for (int m = 0; m < n; m++) {
                double a = Math.sqrt((double) n * n - (double) m * m);
                double b = n >= 2 ? Math.sqrt((double) (n - 1) * (n - 1) - (double) m * m) : 0;
                double p2 = n >= 2 ? pnm[n - 2][m] : 0;
                double d2 = n >= 2 ? dp[n - 2][m] : 0;
                pnm[n][m] = ((2.0 * n - 1) * x * pnm[n - 1][m] - b * p2) / a;
                dp[n][m] = ((2.0 * n - 1) * (x * dp[n - 1][m] - s * pnm[n - 1][m]) - b * d2) / a;
            }
        }

        double north = 0;
        double east = 0;
        double down = 0;
        double ratio = REFERENCE_RADIUS / r;
        double power = ratio * ratio;
        for (int n = 1; n <= degree; n++) {
            power *= ratio;
            for (int m = 0; m <= n; m++) {
                double gnm = g[n][m] + t * gDot[n][m];
                double hnm = h[n][m] + t * hDot[n][m];
                double cos = Math.cos(m * lon);
                double sin = Math.sin(m * lon);
                double sum = gnm * cos + hnm * sin;
                north += power * sum * dp[n][m];
                east += power * m * (gnm * sin - hnm * cos) * pnm[n][m] / s;
                down -= power * (n + 1) * sum * pnm[n][m];
            }
        }
        double tilt = latC - lat;
        double n2 = north * Math.cos(tilt) - down * Math.sin(tilt);
        double d2 = north * Math.sin(tilt) + down * Math.cos(tilt);
        return new Field(n2, east, d2);
    }
}
