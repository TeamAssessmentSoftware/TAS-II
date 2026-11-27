package sa.app.model;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;

/** Who we are and where. Position is empty until a receiver reports one or the user sets it. */
public final class Self {

    public enum Fix { NONE, MANUAL, GPS }

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile String uid;
    private volatile String callsign;
    private volatile String team;
    private volatile String role;
    private volatile GeoPoint position;
    private volatile Fix fix = Fix.NONE;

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

    public GeoPoint position() {
        return position;
    }

    public Fix fix() {
        return fix;
    }

    public void setIdentity(String callsign, String team, String role) {
        this.callsign = callsign;
        this.team = team;
        this.role = role;
        fire();
    }

    public void setManualPosition(GeoPoint p) {
        position = p;
        fix = Fix.MANUAL;
        fire();
    }

    public void clearPosition() {
        position = null;
        fix = Fix.NONE;
        fire();
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }

    public static final List<String> TEAMS = List.of("Cyan", "White", "Yellow", "Orange", "Magenta", "Red", "Maroon",
        "Purple", "Dark Blue", "Blue", "Teal", "Green", "Dark Green", "Brown");
    public static final List<String> ROLES = List.of("Team Member", "Team Lead", "HQ", "Sniper", "Medic",
        "Forward Observer", "RTO", "K9");
}
