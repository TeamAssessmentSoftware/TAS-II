package sa.app.comms;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.Timer;
import sa.app.model.MapItem;
import sa.app.model.MapItemStore;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.geo.GeoPoint;

/** Our shared digital pointers DP1 to DP3, sent again every few seconds while they are on the map. */
public final class DigitalPointers {

    public static final int COUNT = 3;
    static final Duration STALE = Duration.ofSeconds(20);
    static final int RESEND_MS = 5_000;

    private final Supplier<CotBuilders.Identity> identity;
    private final Consumer<CotEvent> send;
    private final MapItemStore store;
    private final GeoPoint[] placed = new GeoPoint[COUNT + 1];
    private final Timer resend;

    public DigitalPointers(Supplier<CotBuilders.Identity> identity, Consumer<CotEvent> send, MapItemStore store) {
        this.identity = identity;
        this.send = send;
        this.store = store;
        this.resend = new Timer(RESEND_MS, e -> sendAll());
        store.addListener(this::changed);
    }

    /** Moves a pointer to a point on the map and sends it at once. */
    public void place(int n, GeoPoint at) {
        check(n);
        placed[n] = GeoPoint.of(at.latitude(), at.longitude());
        sendOne(n);
        if (!resend.isRunning()) {
            resend.start();
        }
    }

    /** Takes a pointer off the map, which tells everyone else it is gone. */
    public void remove(int n) {
        check(n);
        store.remove(uid(n));
    }

    /** Takes every placed pointer off the map. */
    public void removeAll() {
        for (int n = 1; n <= COUNT; n++) {
            if (placed[n] != null) {
                remove(n);
            }
        }
    }

    public boolean isPlaced(int n) {
        check(n);
        return placed[n] != null;
    }

    public String uid(int n) {
        return CotBuilders.digitalPointerUid(identity.get().uid(), n);
    }

    // Sends each placed pointer again so it does not go stale for anyone.
    void sendAll() {
        for (int n = 1; n <= COUNT; n++) {
            if (placed[n] != null) {
                sendOne(n);
            }
        }
        if (!anyPlaced()) {
            resend.stop();
        }
    }

    private void sendOne(int n) {
        CotEvent e = CotBuilders.digitalPointer(identity.get(), n, placed[n].latitude(), placed[n].longitude(), STALE,
            Instant.now());
        store.put(MapItem.from(e, MapItem.Origin.MINE));
        send.accept(e);
    }

    // Follows our pointers when another tool moves or removes them.
    private void changed(MapItem item, boolean removed) {
        if (removed) {
            for (int n = 1; n <= COUNT; n++) {
                if (placed[n] != null && store.get(uid(n)).isEmpty()) {
                    GeoPoint at = placed[n];
                    placed[n] = null;
                    send.accept(CotBuilders.digitalPointer(identity.get(), n, at.latitude(), at.longitude(),
                        Duration.ZERO, Instant.now()));
                }
            }
            if (!anyPlaced()) {
                resend.stop();
            }
            return;
        }
        int n = item == null ? -1 : indexOf(item.uid());
        GeoPoint p = n < 0 ? null : item.position();
        if (p != null && placed[n] != null
            && (p.latitude() != placed[n].latitude() || p.longitude() != placed[n].longitude())) {
            placed[n] = GeoPoint.of(p.latitude(), p.longitude());
            sendOne(n);
        }
    }

    private int indexOf(String uid) {
        for (int n = 1; n <= COUNT; n++) {
            if (uid.equals(uid(n))) {
                return n;
            }
        }
        return -1;
    }

    private boolean anyPlaced() {
        for (int n = 1; n <= COUNT; n++) {
            if (placed[n] != null) {
                return true;
            }
        }
        return false;
    }

    private static void check(int n) {
        if (n < 1 || n > COUNT) {
            throw new IllegalArgumentException("no digital pointer " + n);
        }
    }
}
