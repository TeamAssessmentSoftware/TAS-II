package sa.uas;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.prefs.Preferences;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import sa.api.Host;
import sa.api.MapPoint;
import sa.api.Plugin;

/** Shows MAVLink drones, such as ArduPilot and PX4 aircraft, on the map and shares them with the TAK network. */
public final class UasPlugin implements Plugin {

    static final Preferences PREFS = Preferences.userNodeForPackage(UasPlugin.class);
    static final String UDP_PORT = "udpPort";
    static final String LISTEN = "listenOnStart";
    static final String SHARE = "share";
    static final int DEFAULT_PORT = 14550;
    private static final Duration MAP_EVERY = Duration.ofMillis(250);
    private static final Duration SHARE_EVERY = Duration.ofSeconds(1);

    private Host host;
    private final Map<Integer, Vehicle> vehicles = new LinkedHashMap<>();
    private final Map<Integer, Instant> mapped = new HashMap<>();
    private final Map<Integer, Instant> shared = new HashMap<>();
    private final List<Link> links = new CopyOnWriteArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Timer refresh;
    private boolean dirty;
    private UasPane pane;

    @Override
    public String name() {
        return "UAS";
    }

    @Override
    public String version() {
        String v = UasPlugin.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }

    @Override
    public String description() {
        return "Shows MAVLink drones on the map and shares them with the TAK network";
    }

    @Override
    public void start(Host host) {
        this.host = host;
        host.addButton("Plugins", "UAS", "Connect to drones over MAVLink and show them on the map", this::open);
        if (PREFS.getBoolean(LISTEN, true)) {
            listenUdp(PREFS.getInt(UDP_PORT, DEFAULT_PORT));
        }
        // Redraws the pane a few times a second and marks drones that went quiet.
        refresh = new Timer(500, e -> {
            if (dirty || vehicles.values().stream().anyMatch(v -> v.lost(Instant.now()))) {
                dirty = false;
                listeners.forEach(Runnable::run);
            }
        });
        refresh.start();
    }

    @Override
    public void stop() {
        if (refresh != null) {
            refresh.stop();
        }
        links.forEach(Link::close);
        links.clear();
    }

    @Override
    public JComponent preferences() {
        return UasPane.preferences();
    }

    void open() {
        if (pane == null) {
            pane = new UasPane(this);
        }
        host.showPane("uas", "UAS", pane.component(), true);
    }

    Host host() {
        return host;
    }

    void addListener(Runnable r) {
        listeners.add(r);
    }

    List<Vehicle> vehicles() {
        return new ArrayList<>(vehicles.values());
    }

    List<Link> links() {
        return List.copyOf(links);
    }

    String uid(Vehicle v) {
        return host.selfUid() + ".UAS" + v.system;
    }

    /** Listens on a UDP port, and says so in System Messages when the port is taken. */
    boolean listenUdp(int port) {
        try {
            add(new Link.Udp(port, this::frameLater, this::statusLater));
            return true;
        } catch (IOException e) {
            host.notify("UAS: could not listen on UDP " + port + ": " + e.getMessage());
            return false;
        }
    }

    void connectTcp(String address, int port) {
        add(new Link.Tcp(address, port, this::frameLater, this::statusLater));
    }

    boolean connectSerial(String name, int baud) {
        try {
            add(new Link.Serial(name, baud, this::frameLater, this::statusLater));
            return true;
        } catch (IOException | RuntimeException | LinkageError e) {
            host.notify("UAS: could not open " + name + ": " + e.getMessage());
            return false;
        }
    }

    void close(Link link) {
        link.close();
        links.remove(link);
        dirty = true;
    }

    /** Takes a vehicle off the map and out of the list. */
    void forget(Vehicle v) {
        vehicles.remove(v.system);
        host.remove(uid(v));
        dirty = true;
    }

    /** Sends the vehicle's place again at once, for a name change. */
    void republish(Vehicle v) {
        mapped.remove(v.system);
        shared.remove(v.system);
        publish(v, Instant.now());
    }

    private void add(Link link) {
        links.add(link);
        link.start();
        dirty = true;
    }

    private void frameLater(Mavlink.Frame f) {
        SwingUtilities.invokeLater(() -> frame(f, Instant.now()));
    }

    private void statusLater(String text) {
        SwingUtilities.invokeLater(() -> {
            host.notify("UAS " + text);
            links.removeIf(l -> !l.isOpen());
            dirty = true;
        });
    }

    // Applies one frame from a vehicle, ignoring other ground stations.
    void frame(Mavlink.Frame f, Instant now) {
        if (f.system() == Link.GCS_SYSTEM) {
            return;
        }
        Mavlink.decode(f).ifPresent(m -> {
            if (m instanceof Mavlink.Heartbeat h && h.type() == 6) {
                return;
            }
            Vehicle v = vehicles.computeIfAbsent(f.system(), Vehicle::new);
            boolean changed = v.apply(m, now);
            dirty = true;
            if (changed && v.hasPosition()) {
                publish(v, now);
            }
        });
    }

    // Puts the vehicle on our map and, when sharing is on, sends it to the network, each at its own pace.
    private void publish(Vehicle v, Instant now) {
        MapPoint me = host.self();
        String xml = v.toCot(uid(v), host.selfUid(), me == null ? "" : me.title(), now);
        if (due(mapped, v, now, MAP_EVERY)) {
            host.putCot(xml);
        }
        if (PREFS.getBoolean(SHARE, true) && due(shared, v, now, SHARE_EVERY)) {
            host.sendCot(xml);
        }
    }

    private static boolean due(Map<Integer, Instant> last, Vehicle v, Instant now, Duration every) {
        Instant before = last.get(v.system);
        if (before != null && Duration.between(before, now).compareTo(every) < 0) {
            return false;
        }
        last.put(v.system, now);
        return true;
    }
}
