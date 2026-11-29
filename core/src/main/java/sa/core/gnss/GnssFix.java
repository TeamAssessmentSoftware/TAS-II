package sa.core.gnss;

/** One position from a GNSS receiver, with NaN wherever the receiver gave no value. */
public record GnssFix(double latitude, double longitude, double altitudeMsl, double heightHae, double course,
                      double speed, double accuracy, int satellites, String quality) {

    /** True when the course is known and the receiver is moving fast enough for it to mean something. */
    public boolean moving() {
        return !Double.isNaN(course) && !Double.isNaN(speed) && speed >= 0.5;
    }
}
