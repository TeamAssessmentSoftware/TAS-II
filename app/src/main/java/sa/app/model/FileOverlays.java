package sa.app.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * KML and KMZ files imported onto the map, listed under Overlays ▸ File Overlays. Each keeps the uids of the
 * map items it made, so a whole file can be flown to or removed at once. EDT only.
 */
public final class FileOverlays {

    /** One imported file: its name as the Overlays tree shows it and the items it put in the store. */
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
