package sa.app.gps;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import sa.app.Settings;
import sa.app.model.Self;
import sa.core.gnss.GnssFix;

/** Reads our position from the GPS source chosen in settings and keeps Self up to date. */
public final class GpsService {

    /** Where positions come from. */
    public enum Kind {
        AUTO("Automatic"), SERIAL("Serial or USB receiver"), GPSD("gpsd"), TCP("NMEA over TCP"),
        UDP("NMEA over UDP"), SYSTEM("Windows location"), OFF("Off");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }

        /** The kind with a saved name, or automatic when the name is unknown. */
        public static Kind of(String name) {
            try {
                return valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException | NullPointerException e) {
                return AUTO;
            }
        }
    }

    public static final String SOURCE = "gps.source";
    public static final String PORT = "gps.port";
    public static final String BAUD = "gps.baud";
    public static final String GPSD = "gps.gpsd";
    public static final String TCP = "gps.tcp";
    public static final String UDP = "gps.udp";
    public static final String DEFAULT_GPSD = "127.0.0.1:2947";
    public static final int DEFAULT_UDP = 4349;
    private static final long STALE_MS = 5_000;
    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");

    private final Settings settings;
    private final Self self;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    // Values from the command line that win over settings for this run.
    private final Map<String, String> overrides = new HashMap<>();
    private Thread worker;
    private Thread watchdog;
    private volatile GpsSource current;
    private volatile int generation;
    private volatile String status = "Off";
    private volatile long lastFix;
    private volatile boolean fixing;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(GpsService.class);

    public GpsService(Settings settings, Self self) {
        this.settings = settings;
        this.self = self;
    }

    /** Uses the source named on the command line for this run only. */
    public synchronized void override(String spec) {
        String[] kv = spec.strip().split(":", 2);
        Kind kind = Kind.of(kv[0]);
        overrides.put(SOURCE, kind.name());
        String rest = kv.length > 1 ? kv[1] : "";
        switch (kind) {
            case SERIAL -> {
                int at = rest.lastIndexOf('@');
                overrides.put(PORT, at > 0 ? rest.substring(0, at) : rest);
                overrides.put(BAUD, at > 0 ? rest.substring(at + 1) : "0");
            }
            case GPSD -> overrides.put(GPSD, rest);
            case TCP -> overrides.put(TCP, rest);
            case UDP -> overrides.put(UDP, rest);
            default -> {
            }
        }
    }

    /** Starts reading, and the watchdog that marks a quiet feed stale. */
    public synchronized void start() {
        restart();
        if (watchdog == null) {
            watchdog = Thread.ofVirtual().name("gps-watchdog").start(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        Thread.sleep(1_000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (self.gps() != null && System.currentTimeMillis() - lastFix > STALE_MS) {
                        self.setGpsStale(true);
                    }
                }
            });
        }
    }

    /** Applies the settings again, closing the current source first. */
    public synchronized void restart() {
        stopWorker();
        int gen = ++generation;
        worker = Thread.ofVirtual().name("gps").start(() -> run(gen));
    }

    /** Stops reading and forgets the GPS position. */
    public synchronized void stop() {
        stopWorker();
        generation++;
        if (watchdog != null) {
            watchdog.interrupt();
            watchdog = null;
        }
        setStatus(generation, "Off");
    }

    /** Serial ports on this computer, each as its name and description. */
    public static List<String[]> serialPorts() {
        return SerialGps.ports();
    }

    public String status() {
        return status;
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    private void stopWorker() {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        GpsSource s = current;
        if (s != null) {
            s.close();
        }
        self.clearGps();
    }

    private void run(int gen) {
        Kind kind = Kind.of(get(SOURCE, Kind.AUTO.name()));
        while (gen == generation && !Thread.currentThread().isInterrupted()) {
            if (kind == Kind.OFF) {
                setStatus(gen, "Off");
                return;
            }
            boolean auto = kind == Kind.AUTO;
            boolean[] got = {false};
            List<GpsSource> sources = sources(kind);
            if (sources.isEmpty() && !auto) {
                setStatus(gen, "Windows location is only on Windows");
            }
            for (GpsSource s : sources) {
                if (gen != generation) {
                    return;
                }
                current = s;
                try {
                    // The automatic search tries each candidate quietly.
                    if (!auto) {
                        setStatus(gen, "Connecting to " + s.describe());
                    }
                    Consumer<GnssFix> fixes = f -> {
                        if (gen == generation) {
                            got[0] = true;
                            lastFix = System.currentTimeMillis();
                            self.setGps(f);
                            setStatus(gen, s.describe() + ", " + describe(f), true);
                        }
                    };
                    s.run(fixes, text -> setStatus(gen, text));
                } catch (IOException | RuntimeException e) {
                    if (!auto || got[0]) {
                        setStatus(gen, s.describe() + ": " + e.getMessage());
                    }
                } finally {
                    s.close();
                    current = null;
                    if (gen == generation) {
                        self.clearGps();
                    }
                }
            }
            if (auto && !got[0]) {
                setStatus(gen, "No GPS receiver found; looking again every 10 seconds");
            }
            try {
                Thread.sleep(kind == Kind.AUTO ? 10_000 : 5_000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private List<GpsSource> sources(Kind kind) {
        List<GpsSource> out = new ArrayList<>();
        switch (kind) {
            case SERIAL -> out.add(new SerialGps(get(PORT, ""), parse(get(BAUD, "0"), 0)));
            case GPSD -> out.add(new GpsdGps(get(GPSD, DEFAULT_GPSD)));
            case TCP -> out.add(NetworkGps.tcp(get(TCP, "")));
            case UDP -> out.add(NetworkGps.udp(parse(get(UDP, String.valueOf(DEFAULT_UDP)), DEFAULT_UDP)));
            case SYSTEM -> {
                if (WINDOWS) {
                    out.add(new WindowsLocationGps());
                }
            }
            case AUTO -> {
                // Network and Wi-Fi positioning can be far off, so the search only takes real receivers.
                if (!WINDOWS) {
                    out.add(new GpsdGps(DEFAULT_GPSD));
                }
                for (String port : SerialGps.receivers()) {
                    out.add(new SerialGps(port, 0));
                }
            }
            case OFF -> {
            }
        }
        return out;
    }

    private static String describe(GnssFix f) {
        StringBuilder b = new StringBuilder(f.quality()).append(" fix");
        if (f.satellites() >= 0) {
            b.append(", ").append(f.satellites()).append(" satellites");
        }
        if (!Double.isNaN(f.accuracy())) {
            b.append(String.format(Locale.ROOT, ", about %.0f m", f.accuracy()));
        }
        return b.toString();
    }

    private synchronized String get(String key, String fallback) {
        String v = overrides.get(key);
        return v != null ? v : settings.get(key, fallback);
    }

    private static int parse(String text, int fallback) {
        try {
            return Integer.parseInt(text.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void setStatus(int gen, String text) {
        setStatus(gen, text, false);
    }

    // Logs each change except fix updates after the first.
    private void setStatus(int gen, String text, boolean fix) {
        if (gen != generation || text.equals(status)) {
            return;
        }
        if (!fix || !fixing) {
            LOG.info("GPS: {}", text);
        }
        fixing = fix;
        status = text;
        listeners.forEach(Runnable::run);
    }
}
