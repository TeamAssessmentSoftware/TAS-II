package sa.app.plugins;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.api.Host;
import sa.api.MapPoint;
import sa.api.Plugin;
import sa.app.AppContext;
import sa.app.Product;
import sa.app.model.MapItem;
import sa.app.ui.dock.Pane;
import sa.app.ui.ribbon.Ribbon;
import sa.core.cot.CotEvent;
import sa.core.cot.CotXml;
import sa.core.cot.XmlElement;
import sa.core.geo.GeoPoint;

/** Finds, starts and keeps track of the plugins in the plugins folder. */
public final class Plugins {

    /** A plugin jar and what became of it. */
    public record Entry(Path jar, String name, String version, String description, String status, boolean enabled) {
    }

    /** The plugins found in a jar, with the class loader that keeps the jar open until it is closed. */
    record Found(URLClassLoader loader, List<Plugin> plugins) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            loader.close();
        }
    }

    public static final String DISABLED = "plugins.disabled";
    public static final String REMOVE = "plugins.remove";
    private static final Logger LOG = LoggerFactory.getLogger(Plugins.class);

    private final AppContext app;
    private final Settings settings;
    private final Path dir;
    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private final List<Plugin> running = new CopyOnWriteArrayList<>();
    private final Map<Path, URLClassLoader> loaders = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Ribbon ribbon;

    public Plugins(AppContext app, Path dir) {
        this(app, app.settings, dir);
    }

    Plugins(AppContext app, Settings settings, Path dir) {
        this.app = app;
        this.settings = settings;
        this.dir = dir;
    }

    public Path folder() {
        return dir;
    }

    public List<Entry> entries() {
        return List.copyOf(entries);
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** Starts every plugin that is not turned off, once the main window exists. */
    public void loadAll(Ribbon ribbon) {
        this.ribbon = ribbon;
        entries.clear();
        Set<String> off = disabled();
        List<Path> jars = new ArrayList<>();
        try (DirectoryStream<Path> found = Files.newDirectoryStream(dir, "*.jar")) {
            found.forEach(jars::add);
        } catch (NoSuchFileException e) {
            return;
        } catch (IOException e) {
            LOG.warn("could not list plugins in {}", dir, e);
        }
        jars.sort(null);
        for (Path jar : jars) {
            String file = jar.getFileName().toString();
            if (off.contains(file)) {
                entries.add(new Entry(jar, file, "", "", "Turned off", false));
            } else {
                load(jar);
            }
        }
        fire();
    }

    /** Copies a jar into the plugins folder and starts it. */
    public void install(Path jar) throws IOException {
        Files.createDirectories(dir);
        Path target = dir.resolve(jar.getFileName());
        if (entries.stream().anyMatch(e -> e.jar().equals(target) && e.status().equals("Running"))) {
            throw new IOException(target.getFileName() + " is running; remove it and restart TAS II first");
        }
        Files.copy(jar, target, StandardCopyOption.REPLACE_EXISTING);
        entries.removeIf(e -> e.jar().equals(target));
        load(target);
        fire();
    }

    /** Turns a plugin jar on or off, which takes effect when TAS II next starts. */
    public void setEnabled(Path jar, boolean on) {
        Set<String> off = disabled();
        String file = jar.getFileName().toString();
        if (on) {
            off.remove(file);
        } else {
            off.add(file);
        }
        app.settings.set(DISABLED, String.join(",", off));
        entries.replaceAll(e -> e.jar().equals(jar) ? new Entry(e.jar(), e.name(), e.version(), e.description(),
            on ? "Turns on when TAS II next starts" : "Turns off when TAS II next starts", on) : e);
        fire();
    }

    /** Turns a plugin off and deletes its jar, which a running plugin keeps until TAS II restarts. */
    public void remove(Path jar) throws IOException {
        setEnabled(jar, false);
        try {
            Files.deleteIfExists(jar);
            entries.removeIf(e -> e.jar().equals(jar));
        } catch (IOException e) {
            throw new IOException("could not delete " + jar.getFileName() + " while it is loaded; it stays off and"
                + " can be deleted after a restart", e);
        }
        fire();
    }

    /** Stops every running plugin, and is safe to call twice. */
    public void stopAll() {
        for (Plugin p : running) {
            try {
                p.stop();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("plugin {} did not stop cleanly", p.getClass().getName(), e);
            }
        }
        running.clear();
    }

    /** Plugins a jar offers through the service loader. */
    static List<Plugin> discover(Path jar) throws IOException {
        URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, Plugin.class.getClassLoader());
        try {
            return ServiceLoader.load(Plugin.class, loader).stream().map(ServiceLoader.Provider::get).toList();
        } catch (ServiceConfigurationError | LinkageError e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private void load(Path jar) {
        String file = jar.getFileName().toString();
        List<Plugin> found;
        try {
            found = discover(jar);
        } catch (IOException e) {
            LOG.warn("could not load plugin {}", jar, e);
            entries.add(new Entry(jar, file, "", "", "Could not load: " + e.getMessage(), true));
            return;
        }
        if (found.isEmpty()) {
            entries.add(new Entry(jar, file, "", "", "No plugin in this jar", true));
        }
        for (Plugin p : found) {
            String name = nameOf(p, file);
            try {
                p.start(new PluginHost(name));
                running.add(p);
                entries.add(new Entry(jar, name, p.version(), p.description(), "Running", true));
                LOG.info("plugin {} {} started from {}", name, p.version(), file);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("plugin {} failed to start", name, e);
                entries.add(new Entry(jar, name, "", "", "Failed to start: " + e, true));
            }
        }
    }

    private static String nameOf(Plugin p, String fallback) {
        try {
            String n = p.name();
            return n == null || n.isBlank() ? fallback : n;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private Set<String> disabled() {
        Set<String> off = new LinkedHashSet<>(Arrays.asList(app.settings.get(DISABLED, "").split(",")));
        off.removeIf(String::isBlank);
        return off;
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }

    // What one plugin may do, with its failures reported under its name.
    private final class PluginHost implements Host {
        private final String name;

        PluginHost(String name) {
            this.name = name;
        }

        @Override
        public String version() {
            return Product.VERSION;
        }

        @Override
        public void addButton(String tab, String label, String tooltip, Runnable action) {
            if (ribbon == null) {
                return;
            }
            ribbon.tab(tab).button("plugin:" + name + ":" + label, label, "extension", tooltip, () -> {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    LOG.warn("plugin {} button {} failed", name, label, e);
                    app.notify(name + ": " + label + " failed: " + e.getMessage());
                }
            });
            ribbon.revalidate();
            ribbon.repaint();
        }

        @Override
        public void showPane(String id, String title, JComponent content, boolean right) {
            String pane = "plugin:" + name + ":" + id;
            app.docks.register(new Pane(pane, title, "extension", right ? Pane.Side.RIGHT : Pane.Side.LEFT,
                () -> content));
            app.docks.setOpen(pane, true);
        }

        @Override
        public void notify(String message) {
            app.notify(name + ": " + message);
        }

        @Override
        public MapPoint self() {
            GeoPoint p = app.self.position();
            return p == null ? null
                : new MapPoint(app.self.uid(), app.self.callsign(), "a-f-G-U-C", p.latitude(), p.longitude());
        }

        @Override
        public List<MapPoint> items() {
            return app.store.all().stream().filter(i -> i.position() != null)
                .map(i -> new MapPoint(i.uid(), i.title(), i.cotType(), i.position().latitude(),
                    i.position().longitude()))
                .toList();
        }

        @Override
        public void putPoint(MapPoint point) {
            Instant now = Instant.now();
            XmlElement detail = new XmlElement("detail", Map.of(),
                List.of(XmlElement.of("contact", Map.of("callsign", point.title()))), "");
            CotEvent e = new CotEvent(point.uid(), point.type(), "h-e", now, now, now.plusSeconds(86_400),
                point.latitude(), point.longitude(), CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail,
                null, null, null);
            app.store.put(MapItem.from(e, MapItem.Origin.MINE));
        }

        @Override
        public void remove(String uid) {
            app.store.remove(uid);
        }

        @Override
        public void onItemsChanged(Runnable listener) {
            app.store.addListener((item, removed) -> SwingUtilities.invokeLater(listener));
        }

        @Override
        public void sendCot(String xml) {
            app.comms.publish(CotXml.parse(xml));
        }
    }
}
