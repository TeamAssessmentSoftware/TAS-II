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

/**
 * Mesh and TAK Server connections, our SA beacon, and the route from received CoT into the store.
 */
public final class Comms implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Comms.class);
    private static final long BEACON_SECONDS = 15;

    private final Self self;
    private final MapItemStore store;
    private final ChatLog chat = new ChatLog();
    private final List<java.util.function.Consumer<String>> alertListeners = new CopyOnWriteArrayList<>();
    // who raised each live emergency, so the cancel can name them; ATAK's cancel carries no callsign
    private final Map<String, String> alertsSeen = new ConcurrentHashMap<>();
    // ATAK and TAKX send chat and alerts straight to the endpoint our beacon gives, not to the mesh groups
    private final sa.net.DirectLink direct = new sa.net.DirectLink(this::received);
    private final int directPort;
    private final MeshTransport mesh;
    private final Map<String, TakServerConnection> servers = new ConcurrentHashMap<>();
    private final List<Runnable> statusListeners = new CopyOnWriteArrayList<>();
    // drives the status bar's tx and rx lights: true for traffic out, false for traffic in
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
        this.directPort = direct.start();
        timer.scheduleAtFixedRate(this::beacon, 2, BEACON_SECONDS, TimeUnit.SECONDS);
        timer.scheduleAtFixedRate(() -> SwingUtilities.invokeLater(() -> store.sweep(Instant.now())),
            60, 60, TimeUnit.SECONDS);
        self.addListener(() -> timer.execute(this::beacon));
    }

    /** Told on the EDT when someone raises or cancels an emergency, with a line for the notification list. */
    public void addAlertListener(java.util.function.Consumer<String> l) {
        alertListeners.add(l);
    }

    /** The conversations the Chats pane shows. */
    public ChatLog chat() {
        return chat;
    }

    /** Sends a chat message from us to a conversation and files it there; with no position yet it goes from 0,0. */
    public void sendChat(String conversationId, String room, String text) {
        sa.core.geo.GeoPoint p = self.position();
        CotEvent e = sa.core.cot.GeoChat.message(identity(), conversationId, room, text,
            p == null ? 0 : p.latitude(), p == null ? 0 : p.longitude(), Instant.now());
        // All Chat Rooms goes to everyone we know, a direct chat to that one user, as ATAK sends them
        if (sa.core.cot.GeoChat.ALL_CHAT_ROOMS.equals(conversationId)) {
            publish(e);
            sendDirect(e, contactEndpoints(null));
        } else {
            // a direct chat never goes on the shared mesh groups: servers route it by its marti destination
            servers.values().forEach(s -> s.send(e));
            sendDirect(e, contactEndpoints(conversationId));
        }
        sa.core.cot.GeoChat.read(e).ifPresent(m -> SwingUtilities.invokeLater(() -> chat.add(m, self.uid())));
    }

    /** Contacts' direct endpoints (ip:port:tcp); all of them, or one user's when {@code uid} is set. EDT only. */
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

    // where other clients reach us without a server: our LAN address and the direct port, as TAKX gives it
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
        if (mesh.state() == MeshTransport.State.RUNNING) {
            mesh.send(e);
        }
        servers.values().forEach(s -> s.send(e));
        // alerts and their cancels also go straight to each contact, which is how ATAK delivers its own
        if (e.type().startsWith("b-a-") && SwingUtilities.isEventDispatchThread()) {
            sendDirect(e, contactEndpoints(null));
        }
        trafficListeners.forEach(l -> SwingUtilities.invokeLater(() -> l.accept(true)));
    }

    public CotBuilders.Identity identity() {
        return new CotBuilders.Identity(self.uid(), self.callsign(), self.team(), self.role(), HOST,
            System.getProperty("os.name"), Product.NAME, Product.VERSION);
    }

    // looked up once: a slow resolver must not stall every beacon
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
            publish(CotBuilders.selfSa(identity(), endpoint(), p.latitude(), p.longitude(), p.heightHae(),
                self.fix() == Self.Fix.MANUAL, Instant.now()));
        } catch (RuntimeException e) {
            LOG.warn("SA beacon failed", e);
        }
    }

    private void received(CotEvent e, String source) {
        if (e.uid().equals(self.uid())) {
            return;
        }
        trafficListeners.forEach(l -> SwingUtilities.invokeLater(() -> l.accept(false)));
        if ("t-x-d-d".equals(e.type())) {
            e.detailChild("link").map(l -> l.attr("uid")).ifPresent(uid ->
                SwingUtilities.invokeLater(() -> store.remove(uid)));
            return;
        }
        // an emergency cancel takes the beacon off the map rather than replacing it
        if ("b-a-o-can".equals(e.type())) {
            String who = alertsSeen.remove(e.uid());
            if (who != null) {
                SwingUtilities.invokeLater(() -> {
                    store.remove(e.uid());
                    alertListeners.forEach(l -> l.accept("Alert cancelled: " + who));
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
            SwingUtilities.invokeLater(() -> alertListeners.forEach(l -> l.accept(kind + ": " + who)));
        }
        // chat goes to the Chats pane, never the map; read and delivered receipts are not kept
        if (sa.core.cot.GeoChat.isChatTraffic(e)) {
            sa.core.cot.GeoChat.read(e).ifPresent(m -> SwingUtilities.invokeLater(() -> chat.add(m, self.uid())));
            return;
        }
        // control and ping traffic has no place on the map
        if (e.type().startsWith("t-")) {
            return;
        }
        // our own route or shape coming back from another client stays ours, so Delete still reaches the others
        boolean ours = e.detailChild("creator").map(c -> self.uid().equals(c.attr("uid"))).orElse(false);
        MapItem.Origin origin = ours ? MapItem.Origin.MINE
            : source.startsWith("mesh") || source.startsWith("direct") ? MapItem.Origin.MESH : MapItem.Origin.SERVER;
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
        servers.values().forEach(TakServerConnection::close);
    }
}
