package sa.engine;

/**
 * Where a globe camera is: its eye position, then heading (degrees true), pitch (degrees, -90 looks
 * straight down, 0 at the horizon) and vertical field of view.
 */
public record CameraState(double latitude, double longitude, double height, double heading, double pitch,
                          double fovY) {

    public static final double MIN_HEIGHT = 2.0;
    public static final double MAX_HEIGHT = 60_000_000.0;

    public CameraState {
        latitude = Math.max(-89.999, Math.min(89.999, latitude));
        longitude = sa.core.geo.GeoPoint.normalizeLongitude(longitude);
        height = Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, height));
        heading = ((heading % 360) + 360) % 360;
        pitch = Math.max(-90.0, Math.min(0.0, pitch));
        if (!(fovY > 1 && fovY < 120)) {
            fovY = 50;
        }
    }

    public static CameraState lookingDown(double lat, double lon, double height) {
        return new CameraState(lat, lon, height, 0, -90, 50);
    }

    public CameraState withPosition(double lat, double lon) {
        return new CameraState(lat, lon, height, heading, pitch, fovY);
    }

    public CameraState withHeight(double h) {
        return new CameraState(latitude, longitude, h, heading, pitch, fovY);
    }

    public CameraState withOrientation(double newHeading, double newPitch) {
        return new CameraState(latitude, longitude, height, newHeading, newPitch, fovY);
    }
}
