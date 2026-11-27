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
        timer.scheduleAtFixedRate(this::beacon, 2, BEACON_SECONDS, TimeUnit.SECONDS);
        timer.scheduleAtFixedRate(() -> SwingUtilities.invokeLater(() -> store.sweep(Instant.now())),
            60, 60, TimeUnit.SECONDS);
        self.addListener(() -> timer.execute(this::beacon));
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
            publish(CotBuilders.selfSa(identity(), p.latitude(), p.longitude(), p.heightHae(),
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
        // control and ping traffic has no place on the map
        if (e.type().startsWith("t-")) {
            return;
        }
        MapItem.Origin origin = source.startsWith("mesh") ? MapItem.Origin.MESH : MapItem.Origin.SERVER;
        store.putLater(MapItem.from(e, origin));
    }

    private void fireStatus() {
        statusListeners.forEach(r -> SwingUtilities.invokeLater(r));
    }

    @Override
    public void close() {
        timer.shutdownNow();
        mesh.close();
        servers.values().forEach(TakServerConnection::close);
    }
}
