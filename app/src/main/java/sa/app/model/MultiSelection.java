package sa.app.model;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;

/** Items picked together with the MultiSelector so one action applies to all of them. */
public final class MultiSelection {

    private final Set<String> uids = new LinkedHashSet<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** Replaces the selection with the items whose positions fall inside an outline. */
    public void selectInside(List<GeoPoint> outline, List<MapItem> items) {
        synchronized (this) {
            uids.clear();
            for (MapItem i : items) {
                GeoPoint p = i.shape().map(s -> s.center()).orElse(i.position());
                if (contains(outline, p)) {
                    uids.add(i.uid());
                }
            }
        }
        fire();
    }

    public void remove(String uid) {
        boolean changed;
        synchronized (this) {
            changed = uids.remove(uid);
        }
        if (changed) {
            fire();
        }
    }

    public void clear() {
        synchronized (this) {
            uids.clear();
        }
        fire();
    }

    public synchronized List<String> uids() {
        return List.copyOf(uids);
    }

    /** Whether a point lies inside a closed outline, by ray casting on latitude and longitude. */
    public static boolean contains(List<GeoPoint> outline, GeoPoint p) {
        boolean inside = false;
        int n = outline.size();
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double yi = outline.get(i).latitude();
            double xi = outline.get(i).longitude();
            double yj = outline.get(j).latitude();
            double xj = outline.get(j).longitude();
            if ((yi > p.latitude()) != (yj > p.latitude())
                && p.longitude() < (xj - xi) * (p.latitude() - yi) / (yj - yi) + xi) {
                inside = !inside;
            }
        }
        return inside;
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
