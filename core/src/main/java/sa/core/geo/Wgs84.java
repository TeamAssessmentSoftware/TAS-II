package sa.core.geo;

/** WGS84 ellipsoid constants. */
public final class Wgs84 {
    public static final double A = 6_378_137.0;
    public static final double F = 1.0 / 298.257_223_563;
    public static final double B = A * (1.0 - F);
    public static final double E2 = F * (2.0 - F);
    public static final double E = Math.sqrt(E2);
    // Second eccentricity squared.
    public static final double EP2 = E2 / (1.0 - E2);

    private Wgs84() {
    }
}
