package sa.app.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;

/** Positions of every point item over time, and the moment being replayed when not live. */
public final class Playback {

    /** Most positions kept per item before the oldest are dropped. */
    public static final int MAX_PER_ITEM = 5000;

    /** Where an item was at a moment. */
    public record Fix(Instant time, GeoPoint point) {
    }

    /** An item's name and position at the replayed moment. */
    public record Ghost(String uid, String title, GeoPoint point) {
    }

    private final Map<String, List<Fix>> fixes = new HashMap<>();
    private final Map<String, String> titles = new HashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile Instant cursor;

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** Adds an item's position at a time, ignoring repeats of the last one. */
    public synchronized void record(String uid, String title, GeoPoint p, Instant time) {
        if (p == null || time == null) {
            return;
        }
        titles.put(uid, title);
        List<Fix> list = fixes.computeIfAbsent(uid, k -> new ArrayList<>());
        if (!list.isEmpty()) {
            Fix last = list.get(list.size() - 1);
            if (last.point().equals(p) || time.isBefore(last.time())) {
                return;
            }
        }
        if (list.size() >= MAX_PER_ITEM) {
            list.remove(0);
        }
        list.add(new Fix(time, p));
    }

    /** First and last recorded times, or null when nothing was recorded. */
    public synchronized Instant[] span() {
        Instant first = null;
        Instant last = null;
        for (List<Fix> list : fixes.values()) {
            if (list.isEmpty()) {
                continue;
            }
            Instant a = list.get(0).time();
            Instant b = list.get(list.size() - 1).time();
            first = first == null || a.isBefore(first) ? a : first;
            last = last == null || b.isAfter(last) ? b : last;
        }
        return first == null ? null : new Instant[] {first, last};
    }

    /** Each item's last position at or before a moment. */
    public synchronized List<Ghost> at(Instant t) {
        List<Ghost> out = new ArrayList<>();
        for (Map.Entry<String, List<Fix>> e : fixes.entrySet()) {
            Fix best = null;
            for (Fix f : e.getValue()) {
                if (f.time().isAfter(t)) {
                    break;
                }
                best = f;
            }
            if (best != null) {
                out.add(new Ghost(e.getKey(), titles.getOrDefault(e.getKey(), e.getKey()), best.point()));
            }
        }
        return out;
    }

    /** The replayed moment, or null while live. */
    public Instant cursor() {
        return cursor;
    }

    /** Moves the replayed moment, or returns to live with null. */
    public void seek(Instant t) {
        cursor = t;
        listeners.forEach(Runnable::run);
    }

    public synchronized void clear() {
        fixes.clear();
        titles.clear();
        cursor = null;
        listeners.forEach(Runnable::run);
    }
}
