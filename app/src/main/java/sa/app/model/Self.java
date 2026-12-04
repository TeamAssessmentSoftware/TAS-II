package sa.app.model;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;
import sa.core.gnss.GnssFix;

/** Our own identity and position. */
public final class Self {

    public enum Fix { NONE, MANUAL, GPS }

    /** Marker types offered under Display Type, as name and CoT type. */
    public static final List<java.util.Map.Entry<String, String>> DISPLAY_TYPES = List.of(
        java.util.Map.entry("Ground", "a-f-G-U-C"), java.util.Map.entry("Infantry", "a-f-G-U-C-I"),
        java.util.Map.entry("Armored", "a-f-G-U-C-A"), java.util.Map.entry("Ground Vehicle", "a-f-G-E-V"),
        java.util.Map.entry("Air", "a-f-A"), java.util.Map.entry("Rotary Wing", "a-f-A-M-H"),
        java.util.Map.entry("Sea Surface", "a-f-S"));

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile String uid;
    private volatile String callsign;
    private volatile String team;
    private volatile String role;
    private volatile String type = sa.core.cot.CotBuilders.Identity.DEFAULT_TYPE;
    private volatile String email = "";
    private volatile String urn = "";
    private volatile GeoPoint manual;
    private volatile GnssFix gps;
    private volatile boolean stale;

    public Self(String uid, String callsign, String team, String role) {
        this.uid = uid;
        this.callsign = callsign;
        this.team = team;
        this.role = role;
    }

    public String uid() {
        return uid;
    }

    public String callsign() {
        return callsign;
    }

    public String team() {
        return team;
    }

    public String role() {
        return role;
    }

    /** Our position, from GPS while it has a fix and otherwise as set by hand. */
    public GeoPoint position() {
        GnssFix g = gps;
        return g != null ? new GeoPoint(g.latitude(), g.longitude(), g.heightHae()) : manual;
    }

    public Fix fix() {
        return gps != null ? Fix.GPS : manual != null ? Fix.MANUAL : Fix.NONE;
    }

    /** The latest GPS fix, or null without one. */
    public GnssFix gps() {
        return gps;
    }

    /** True when the GPS feed has gone quiet and the fix is old. */
    public boolean stale() {
        return stale;
    }

    public void setGps(GnssFix fix) {
        gps = fix;
        stale = false;
        fire();
    }

    public void setGpsStale(boolean value) {
        if (stale != value) {
            stale = value;
            fire();
        }
    }

    public void clearGps() {
        if (gps != null || stale) {
            gps = null;
            stale = false;
            fire();
        }
    }

    public void setIdentity(String callsign, String team, String role) {
        this.callsign = callsign;
        this.team = team;
        this.role = role;
        fire();
    }

    /** The CoT type our marker goes out as. */
    public String type() {
        return type;
    }

    public String email() {
        return email;
    }

    /** The unit reference number, or empty. */
    public String urn() {
        return urn;
    }

    /** Sets the marker type, email and unit reference number sent with our position. */
    public void setProfile(String type, String email, String urn) {
        this.type = type == null || type.isBlank() ? sa.core.cot.CotBuilders.Identity.DEFAULT_TYPE : type;
        this.email = email == null ? "" : email.strip();
        this.urn = urn == null ? "" : urn.strip();
        fire();
    }

    public void setManualPosition(GeoPoint p) {
        manual = p;
        fire();
    }

    public void clearPosition() {
        manual = null;
        fire();
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }

    public static final List<String> TEAMS = List.of("Cyan", "White", "Yellow", "Orange", "Magenta", "Red", "Maroon",
        "Purple", "Dark Blue", "Blue", "Teal", "Green", "Dark Green", "Brown");
    public static final List<String> ROLES = List.of("Team Member", "Team Lead", "HQ", "Sniper", "Medic",
        "Forward Observer", "RTO", "K9");
}
