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

/** The single store of map items, owned by the EDT. */
public final class MapItemStore {

    public interface Listener {
        void changed(MapItem item, boolean removed);
    }

    private final Map<String, MapItem> items = new LinkedHashMap<>();
    // Earlier versions of each item, for Undo and the Device Log.
    private final Map<String, java.util.Deque<MapItem>> history = new java.util.HashMap<>();
    private static final int HISTORY = 50;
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
        // Ignore late, older updates.
        if (old != null && old.updated() != null && item.updated() != null && item.updated().isBefore(old.updated())) {
            return;
        }
        if (old != null) {
            java.util.Deque<MapItem> past = history.computeIfAbsent(item.uid(), k -> new java.util.ArrayDeque<>());
            past.push(old);
            while (past.size() > HISTORY) {
                past.removeLast();
            }
        }
        items.put(item.uid(), item);
        listeners.forEach(l -> l.changed(item, false));
    }

    /** An item's earlier versions, newest first, as they were before each update. */
    public List<MapItem> history(String uid) {
        assertEdt();
        return List.copyOf(history.getOrDefault(uid, new java.util.ArrayDeque<>()));
    }

    /** Puts an item back the way it was before its last update, and says whether there was one. */
    public boolean undo(String uid, Instant now) {
        assertEdt();
        java.util.Deque<MapItem> past = history.get(uid);
        MapItem current = items.get(uid);
        if (past == null || past.isEmpty() || current == null) {
            return false;
        }
        MapItem before = past.pop();
        // Our own items are stamped again so the restored version goes out as the newest.
        if (before.origin() == MapItem.Origin.MINE && before.lastEvent() != null) {
            before = before.movedTo(before.position(), now);
        }
        items.put(uid, before);
        listeners.forEach(l -> l.changed(items.get(uid), false));
        return true;
    }

    /** Adds many items with one change notice. */
    public void putAll(Collection<MapItem> batch) {
        assertEdt();
        batch.forEach(i -> items.put(i.uid(), i));
        listeners.forEach(l -> l.changed(null, false));
    }

    /** Removes many items with one change notice. */
    public void removeAll(Collection<String> uids) {
        assertEdt();
        boolean any = false;
        for (String uid : uids) {
            any |= items.remove(uid) != null;
            hidden.remove(uid);
            history.remove(uid);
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
        history.remove(uid);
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

    /** Hides or shows an item without removing it. */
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

    /** Drops stale contacts and received markers an hour after they go stale. */
    public void sweep(Instant now) {
        sweep(now, true, true, java.time.Duration.ofHours(1));
    }

    /** Drops received items once they have been stale for the grace time, unknown ones and unarchived ones as chosen. */
    public void sweep(Instant now, boolean expireMarkers, boolean expireUnknown, java.time.Duration grace) {
        List<String> drop = new ArrayList<>();
        for (MapItem i : items.values()) {
            boolean received = i.origin() == MapItem.Origin.MESH || i.origin() == MapItem.Origin.SERVER
                || i.origin() == MapItem.Origin.PLUGIN;
            boolean archived = i.lastEvent() != null && i.lastEvent().detailChild("archive").isPresent();
            boolean unknown = i.cotType() != null && i.cotType().startsWith("a-u");
            boolean expires = unknown ? expireUnknown : expireMarkers;
            if (received && !archived && expires && i.stale() != null && now.isAfter(i.stale().plus(grace))) {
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
