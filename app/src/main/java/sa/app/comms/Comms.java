package sa.app.comms;

import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.Product;
import sa.app.model.MapItem;
import sa.app.model.MapItemStore;
import sa.app.model.Self;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.geo.GeoPoint;
import sa.net.MeshTransport;
import sa.net.TakServerConnection;

/** Mesh and TAK Server connections, our SA beacon, and routing of received CoT. */
public final class Comms implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Comms.class);
    private static final long BEACON_SECONDS = 15;
    private volatile boolean reporting = true;
    private volatile long reportSeconds = BEACON_SECONDS;
    private volatile boolean dynamic = true;
    private volatile GeoPoint lastSent;
    private volatile long lastSentAt;
    private volatile String lastWho = "";
    private volatile boolean expireMarkers = true;
    private volatile boolean expireUnknown = true;
    private volatile long expireMinutes = 60;

    private final Self self;
    private final MapItemStore store;
    private final ChatLog chat = new ChatLog();
    // Listeners told the alert item's uid and a line about it.
    private final List<java.util.function.BiConsumer<String, String>> alertListeners = new CopyOnWriteArrayList<>();
    // Callsign behind each live emergency, since cancels carry none.
    private final Map<String, String> alertsSeen = new ConcurrentHashMap<>();
    // Receives chat and alerts sent directly to our endpoint.
    private final sa.net.DirectLink direct = new sa.net.DirectLink(this::received);
    private final int directPort;
    private final MeshTransport mesh;
    private final sa.net.CotPorts ports;
    private final Map<String, TakServerConnection> servers = new ConcurrentHashMap<>();
    private final List<Runnable> statusListeners = new CopyOnWriteArrayList<>();
    // Listeners for the tx and rx lights, told true for sent and false for received.
    private final List<java.util.function.Consumer<Boolean>> trafficListeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sa-beacon");
        t.setDaemon(true);
        return t;
    });

    public Comms(Self self, MapItemStore store) {
        this.self = self;
        this.store = store;
        this.mesh = new MeshTransport(self.uid(), this::received);
        this.ports = new sa.net.CotPorts(self.uid(), this::received);
        this.directPort = direct.start();
        timer.scheduleAtFixedRate(() -> {
            if (reporting && System.currentTimeMillis() - lastSentAt >= reportSeconds * 1000L) {
                beacon();
            }
        }, 2, 1, TimeUnit.SECONDS);
        timer.scheduleAtFixedRate(() -> SwingUtilities.invokeLater(() -> store.sweep(Instant.now(), expireMarkers,
            expireUnknown, java.time.Duration.ofMinutes(expireMinutes))), 60, 60, TimeUnit.SECONDS);
        self.addListener(() -> {
            try {
                timer.execute(() -> {
                    if (reporting && dynamic && reportDue()) {
                        beacon();
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // The app is closing.
            }
        });
    }

    // A GPS move goes out after 5 meters and 3 seconds, and any other change of ours at once.
    /** The TCP port other clients send chats and alerts to directly, or 0 when it did not open. */
    public int directPort() {
        return Math.max(0, directPort);
    }

    /** Turns our position reports on or off, sets how often they go out, and whether moves send one sooner. */
    public void setReporting(boolean on, long everySeconds, boolean onMove) {
        reporting = on;
        reportSeconds = Math.max(1, everySeconds);
        dynamic = onMove;
    }

    /** Opens the user's extra inputs and outputs, returning a line for each that failed. */
    public List<String> setPorts(List<sa.net.CotPorts.Port> list) {
        ports.apply(list);
        return ports.problems();
    }

    /** Sets whether received markers and unknown markers are removed, and how many minutes after going stale. */
    public void setExpiry(boolean markers, boolean unknown, long minutes) {
        expireMarkers = markers;
        expireUnknown = unknown;
        expireMinutes = Math.max(0, minutes);
    }

    private String who() {
        return String.join("|", self.callsign(), self.team(), self.role(), self.type(), self.email(), self.urn());
    }

    private boolean reportDue() {
        GeoPoint p = self.position();
        String who = who();
        if (p == null || self.fix() != Self.Fix.GPS || !who.equals(lastWho) || lastSent == null) {
            return true;
        }
        return System.currentTimeMillis() - lastSentAt >= 3_000
            && sa.core.geo.Geodesy.inverse(lastSent, p).distanceMeters() >= 5;
    }

    /** Adds a listener told the uid and a line about each emergency raised or canceled by others. */
    public void addAlertListener(java.util.function.BiConsumer<String, String> l) {
        alertListeners.add(l);
    }

    /** The conversations the Chats pane shows. */
    public ChatLog chat() {
        return chat;
    }

    /** Sends a chat message to a conversation and files it there. */
    public void sendChat(String conversationId, String room, String text) {
        sa.core.geo.GeoPoint p = self.position();
        CotEvent e = sa.core.cot.GeoChat.message(identity(), conversationId, room, text,
            p == null ? 0 : p.latitude(), p == null ? 0 : p.longitude(), Instant.now());
        // All Chat Rooms goes to everyone and a direct chat to one user.
        if (sa.core.cot.GeoChat.ALL_CHAT_ROOMS.equals(conversationId)) {
            publish(e);
            sendDirect(e, contactEndpoints(null));
        } else {
            // Direct chats skip the mesh, and servers route them by destination.
            servers.values().forEach(s -> s.send(e));
            sendDirect(e, contactEndpoints(conversationId));
        }
        sa.core.cot.GeoChat.read(e).ifPresent(m -> SwingUtilities.invokeLater(() -> chat.add(m, self.uid())));
    }

    /** Returns contacts' direct endpoints, or one user's when a uid is given. */
    private java.util.List<String> contactEndpoints(String uid) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (sa.app.model.MapItem i : store.all()) {
            if (i.kind() != sa.app.model.MapItem.Kind.CONTACT || i.lastEvent() == null || (uid != null && !uid.equals(i.uid()))) {
                continue;
            }
            i.lastEvent().detailChild("contact").map(c -> c.attr("endpoint"))
                .filter(ep -> ep != null && ep.endsWith(":tcp") && !ep.startsWith("*")).ifPresent(out::add);
        }
        return out;
    }

    private void sendDirect(CotEvent e, java.util.List<String> endpoints) {
        if (!endpoints.isEmpty()) {
            timer.execute(() -> endpoints.forEach(ep -> sa.net.DirectLink.send(ep, e)));
        }
    }

    // Our LAN address and direct port.
    private String endpoint() {
        String ip = directPort > 0 ? sa.net.DirectLink.lanAddress() : null;
        return ip == null ? "*:-1:stcp" : ip + ":" + directPort + ":tcp";
    }

    public void setMeshEnabled(boolean on) {
        if (on) {
            mesh.start();
        } else {
            mesh.stop();
        }
        fireStatus();
    }

    public MeshTransport mesh() {
        return mesh;
    }

    public void addServer(TakServerConnection.Config cfg) {
        TakServerConnection c = new TakServerConnection(cfg, self.uid(), this::received);
        c.addStateListener(s -> fireStatus());
        TakServerConnection old = servers.put(cfg.label(), c);
        if (old != null) {
            old.close();
        }
        c.start();
        fireStatus();
    }

    public void removeServer(String label) {
        TakServerConnection c = servers.remove(label);
        if (c != null) {
            c.close();
        }
        fireStatus();
    }

    public Map<String, TakServerConnection> servers() {
        return servers;
    }

    public void addTrafficListener(java.util.function.Consumer<Boolean> l) {
        trafficListeners.add(l);
    }

    public void addStatusListener(Runnable r) {
        statusListeners.add(r);
    }

    /** Sends to the mesh and every connected server. */
    public void publish(CotEvent e) {
        // Range fans are ours only, since other TAK clients cannot show them.
        if (sa.core.cot.RangeFans.isFan(e)) {
            return;
        }
        if (mesh.state() == MeshTransport.State.RUNNING) {
            mesh.send(e);
        }
        servers.values().forEach(s -> s.send(e));
        ports.send(e);
        // Alerts also go directly to each contact.
        if (e.type().startsWith("b-a-") && SwingUtilities.isEventDispatchThread()) {
            sendDirect(e, contactEndpoints(null));
        }
        trafficListeners.forEach(l -> SwingUtilities.invokeLater(() -> l.accept(true)));
    }

    public CotBuilders.Identity identity() {
        return new CotBuilders.Identity(self.uid(), self.callsign(), self.team(), self.role(), HOST,
            System.getProperty("os.name"), Product.NAME, Product.VERSION, self.type(), self.email(), self.urn());
    }

    // Looked up once so a slow resolver cannot stall the beacon.
    private static final String HOST = hostName();

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (java.io.IOException e) {
            return "desktop";
        }
    }

    private void beacon() {
        try {
            GeoPoint p = self.position();
            if (p == null) {
                return;
            }
            lastSent = p;
            lastSentAt = System.currentTimeMillis();
            lastWho = who();
            sa.core.gnss.GnssFix g = self.gps();
            publish(CotBuilders.selfSa(identity(), endpoint(), p.latitude(), p.longitude(), p.heightHae(),
                self.fix() == Self.Fix.MANUAL, g == null ? Double.NaN : g.course(), g == null ? Double.NaN : g.speed(),
                g == null ? Double.NaN : g.accuracy(), Instant.now()));
        } catch (RuntimeException e) {
            LOG.warn("SA beacon failed", e);
        }
    }

    private void received(CotEvent e, String source) {
        // Our own position and digital pointers coming back to us are skipped.
        if (e.uid().equals(self.uid()) || e.uid().startsWith(self.uid() + ".SPI")) {
            return;
        }
        trafficListeners.forEach(l -> SwingUtilities.invokeLater(() -> l.accept(false)));
        if ("t-x-d-d".equals(e.type())) {
            e.detailChild("link").map(l -> l.attr("uid")).ifPresent(uid ->
                SwingUtilities.invokeLater(() -> store.remove(uid)));
            return;
        }
        // A cancel removes the emergency beacon.
        if ("b-a-o-can".equals(e.type())) {
            String who = alertsSeen.remove(e.uid());
            if (who != null) {
                SwingUtilities.invokeLater(() -> {
                    store.remove(e.uid());
                    alertListeners.forEach(l -> l.accept(e.uid(), "Alert canceled: " + who));
                });
            }
            return;
        }
        if (e.type().startsWith("b-a-") && !alertsSeen.containsKey(e.uid())) {
            String kind = e.detailChild("emergency").map(x -> x.attr("type")).filter(s -> s != null && !s.isBlank())
                .orElse("Alert");
            String who = e.detailChild("emergency").map(x -> x.text()).filter(s -> !s.isBlank())
                .orElse(e.callsign().orElse(e.uid()));
            alertsSeen.put(e.uid(), who);
            SwingUtilities.invokeLater(() -> alertListeners.forEach(l -> l.accept(e.uid(), kind + ": " + who)));
        }
        // Chat goes to the Chats pane, not the map.
        if (sa.core.cot.GeoChat.isChatTraffic(e)) {
            sa.core.cot.GeoChat.read(e).ifPresent(m -> SwingUtilities.invokeLater(() -> chat.add(m, self.uid())));
            return;
        }
        // Skip control and ping traffic.
        if (e.type().startsWith("t-")) {
            return;
        }
        // Our own items echoed back by others stay ours.
        boolean ours = e.detailChild("creator").map(c -> self.uid().equals(c.attr("uid"))).orElse(false);
        MapItem.Origin origin = ours ? MapItem.Origin.MINE
            : source.startsWith("mesh") || source.startsWith("direct") || source.startsWith("udp:") ? MapItem.Origin.MESH
            : MapItem.Origin.SERVER;
        store.putLater(MapItem.from(e, origin));
    }

    private void fireStatus() {
        statusListeners.forEach(r -> SwingUtilities.invokeLater(r));
    }

    @Override
    public void close() {
        timer.shutdownNow();
        direct.close();
        mesh.close();
        ports.close();
        servers.values().forEach(TakServerConnection::close);
    }
}
