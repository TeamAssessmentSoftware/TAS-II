package sa.app.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/** Imported KML and KMZ files and the items each one made. */
public final class FileOverlays {

    /** One imported file with its name and item uids. */
    public record Overlay(String id, String name, List<String> uids) {
        public Overlay {
            uids = List.copyOf(uids);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private final List<Overlay> overlays = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public void add(Overlay o) {
        overlays.add(o);
        fire();
    }

    public void remove(String id) {
        if (overlays.removeIf(o -> o.id().equals(id))) {
            fire();
        }
    }

    public void clear() {
        if (!overlays.isEmpty()) {
            overlays.clear();
            fire();
        }
    }

    public List<Overlay> all() {
        return List.copyOf(overlays);
    }

    public Optional<Overlay> get(String id) {
        return overlays.stream().filter(o -> o.id().equals(id)).findFirst();
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
