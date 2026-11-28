package sa.app.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;

/**
 * The one source of truth for map items. Lives on the EDT; transports hand items in with
 * {@link #putLater}. Listeners run on the EDT.
 */
public final class MapItemStore {

    public interface Listener {
        void changed(MapItem item, boolean removed);
    }

    private final Map<String, MapItem> items = new LinkedHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private String selected;
    private final java.util.Set<String> hidden = new java.util.HashSet<>();

    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void putLater(MapItem item) {
        SwingUtilities.invokeLater(() -> put(item));
    }

    public void put(MapItem item) {
        assertEdt();
        MapItem old = items.get(item.uid());
        // an older update arriving late must not move an item backwards
        if (old != null && old.updated() != null && item.updated() != null && item.updated().isBefore(old.updated())) {
            return;
        }
        items.put(item.uid(), item);
        listeners.forEach(l -> l.changed(item, false));
    }

    /** Adds many items with one change notice, so a large KML import does not refresh every list per item. */
    public void putAll(Collection<MapItem> batch) {
        assertEdt();
        batch.forEach(i -> items.put(i.uid(), i));
        listeners.forEach(l -> l.changed(null, false));
    }

    /** Removes many items with one change notice; used when a file overlay is removed. */
    public void removeAll(Collection<String> uids) {
        assertEdt();
        boolean any = false;
        for (String uid : uids) {
            any |= items.remove(uid) != null;
            hidden.remove(uid);
        }
        if (selected != null && !items.containsKey(selected)) {
            selected = null;
        }
        if (any) {
            listeners.forEach(l -> l.changed(null, true));
        }
    }

    public void remove(String uid) {
        assertEdt();
        MapItem old = items.remove(uid);
        if (old != null) {
            if (uid.equals(selected)) {
                selected = null;
            }
            listeners.forEach(l -> l.changed(old, true));
        }
    }

    public Optional<MapItem> get(String uid) {
        return Optional.ofNullable(items.get(uid));
    }

    public Collection<MapItem> all() {
        return Collections.unmodifiableCollection(items.values());
    }

    public List<MapItem> ofKind(MapItem.Kind kind) {
        List<MapItem> out = new ArrayList<>();
        for (MapItem i : items.values()) {
            if (i.kind() == kind) {
                out.add(i);
            }
        }
        return out;
    }

    /** Hidden items stay in the store but are not drawn; Overlays can show them again. */
    public void setHidden(String uid, boolean hide) {
        boolean changed = hide ? hidden.add(uid) : hidden.remove(uid);
        if (changed) {
            get(uid).ifPresent(i -> listeners.forEach(l -> l.changed(i, false)));
        }
    }

    public boolean isHidden(String uid) {
        return hidden.contains(uid);
    }

    public void select(String uid) {
        selected = uid;
        MapItem item = uid == null ? null : items.get(uid);
        listeners.forEach(l -> l.changed(item, false));
    }

    public Optional<MapItem> selected() {
        return selected == null ? Optional.empty() : get(selected);
    }

    /**
     * Drops contacts and received markers that went stale long ago. Our own items, imported files and items
     * sent with archive (routes and shapes, which ATAK keeps) stay.
     */
    public void sweep(Instant now) {
        List<String> drop = new ArrayList<>();
        for (MapItem i : items.values()) {
            boolean received = i.origin() == MapItem.Origin.MESH || i.origin() == MapItem.Origin.SERVER;
            boolean archived = i.lastEvent() != null && i.lastEvent().detailChild("archive").isPresent();
            if (received && !archived && i.stale() != null && now.isAfter(i.stale().plusSeconds(3600))) {
                drop.add(i.uid());
            }
        }
        drop.forEach(this::remove);
    }

    private static void assertEdt() {
        if (!SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("MapItemStore is EDT-only");
        }
    }
}
