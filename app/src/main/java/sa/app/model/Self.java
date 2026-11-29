package sa.app.model;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;
import sa.core.gnss.GnssFix;

/** Our own identity and position. */
public final class Self {

    public enum Fix { NONE, MANUAL, GPS }

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile String uid;
    private volatile String callsign;
    private volatile String team;
    private volatile String role;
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
