package sa.api;

/** A point on the map with its CoT type, such as a-h-G for a hostile ground unit. */
public record MapPoint(String uid, String title, String type, double latitude, double longitude) {
}
