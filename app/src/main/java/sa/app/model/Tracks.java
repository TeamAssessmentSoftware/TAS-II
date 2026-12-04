package sa.app.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Breadcrumb trails recorded for map items while their tracking is on. */
public final class Tracks {

    /** Most fixes one trail keeps before dropping its oldest. */
    public static final int MAX_FIXES = 5000;

    /** Default smallest move in meters that adds a fix. */
    public static final double MIN_STEP_METERS = 2;
    private volatile double minStep = MIN_STEP_METERS;

    /** Sets the smallest move in meters that adds a fix. */
    public void setMinStep(double meters) {
        minStep = Math.max(0, meters);
    }

    /** One recorded position. */
    public record Fix(Instant time, GeoPoint point) {
    }

    /** A trail with its name and whether it is still recording. */
    public record Track(String uid, String name, List<Fix> fixes, boolean recording) {
        public Track {
            fixes = List.copyOf(fixes);
        }

        /** Length along the trail in meters. */
        public double lengthMeters() {
            double sum = 0;
            for (int i = 1; i < fixes.size(); i++) {
                sum += Geodesy.inverse(fixes.get(i - 1).point(), fixes.get(i).point()).distanceMeters();
            }
            return sum;
        }
    }

    private final Map<String, Track> tracks = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** Starts recording an item, keeping any trail it already has. */
    public synchronized void start(String uid, String name) {
        Track t = tracks.get(uid);
        tracks.put(uid, new Track(uid, name, t == null ? List.of() : t.fixes(), true));
        fire();
    }

    public synchronized void stop(String uid) {
        Track t = tracks.get(uid);
        if (t != null && t.recording()) {
            tracks.put(uid, new Track(uid, t.name(), t.fixes(), false));
            fire();
        }
    }

    /** Starts or stops recording an item, doing nothing when it is already in that state. */
    public synchronized void setRecording(String uid, String name, boolean on) {
        if (on && !isRecording(uid)) {
            start(uid, name);
        } else if (!on) {
            stop(uid);
        }
    }

    public synchronized boolean isRecording(String uid) {
        Track t = tracks.get(uid);
        return t != null && t.recording();
    }

    /** Adds a position to a recording trail when it moved far enough from the last one. */
    public void record(String uid, GeoPoint p, Instant time) {
        synchronized (this) {
            Track t = tracks.get(uid);
            if (t == null || !t.recording() || p == null) {
                return;
            }
            List<Fix> fixes = t.fixes();
            if (!fixes.isEmpty()
                && Geodesy.inverse(fixes.get(fixes.size() - 1).point(), p).distanceMeters() < minStep) {
                return;
            }
            List<Fix> next = new ArrayList<>(fixes.size() + 1);
            next.addAll(fixes.size() >= MAX_FIXES ? fixes.subList(fixes.size() - MAX_FIXES + 1, fixes.size()) : fixes);
            next.add(new Fix(time, p));
            tracks.put(uid, new Track(uid, t.name(), next, true));
        }
        fire();
    }

    public synchronized void remove(String uid) {
        if (tracks.remove(uid) != null) {
            fire();
        }
    }

    /** Drops every trail's points and stops all recording. */
    public void clear() {
        synchronized (this) {
            tracks.clear();
        }
        fire();
    }

    public synchronized List<Track> all() {
        return List.copyOf(tracks.values());
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
