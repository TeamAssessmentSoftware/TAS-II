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
import java.util.concurrent.ConcurrentHashMap;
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
import sa.app.Settings;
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
    private final Path bundled;
    private final List<Entry> entries = new CopyOnWriteArrayList<>();
    private final List<Plugin> running = new CopyOnWriteArrayList<>();
    private final Map<Path, URLClassLoader> loaders = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private Ribbon ribbon;

    public Plugins(AppContext app, Path dir) {
        this(app, app.settings, dir, bundledFolder());
    }

    Plugins(AppContext app, Settings settings, Path dir) {
        this(app, settings, dir, null);
    }

    Plugins(AppContext app, Settings settings, Path dir, Path bundled) {
        this.app = app;
        this.settings = settings;
        this.dir = dir;
        this.bundled = bundled;
    }

    /** The folder of plugins that ship with TAS II, beside its own jars, or null when running from classes. */
    static Path bundledFolder() {
        try {
            Path jar = Path.of(Plugins.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path folder = Files.isRegularFile(jar) ? jar.getParent().resolve("plugins") : null;
            return folder != null && Files.isDirectory(folder) ? folder : null;
        } catch (java.net.URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    // Whether a jar is one that ships with TAS II, which can be turned off but not deleted.
    private boolean isBundled(Path jar) {
        return bundled != null && jar.getParent() != null && jar.getParent().equals(bundled);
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
        applyStaged();
        Set<String> gone = deletePending();
        Set<String> off = names(DISABLED);
        List<Path> jars = new ArrayList<>();
        try (DirectoryStream<Path> found = Files.newDirectoryStream(dir, "*.jar")) {
            found.forEach(jars::add);
        } catch (NoSuchFileException e) {
            // No plugins of the user's own yet.
        } catch (IOException e) {
            LOG.warn("could not list plugins in {}", dir, e);
        }
        jars.sort(null);
        // Plugins that ship with TAS II come after, unless the user installed a jar of the same name.
        if (bundled != null) {
            Set<String> own = new java.util.HashSet<>();
            jars.forEach(j -> own.add(j.getFileName().toString()));
            List<Path> shipped = new ArrayList<>();
            try (DirectoryStream<Path> found = Files.newDirectoryStream(bundled, "*.jar")) {
                found.forEach(j -> {
                    if (!own.contains(j.getFileName().toString())) {
                        shipped.add(j);
                    }
                });
            } catch (IOException e) {
                LOG.warn("could not list the plugins in {}", bundled, e);
            }
            shipped.sort(null);
            jars.addAll(shipped);
        }
        for (Path jar : jars) {
            String file = jar.getFileName().toString();
            if (gone.contains(file)) {
                entries.add(new Entry(jar, file, "", "", "Could not delete; delete it from the plugins folder", false));
            } else if (off.contains(file)) {
                entries.add(new Entry(jar, file, "", "", "Turned off", false));
            } else {
                load(jar);
            }
        }
        fire();
    }

    /** Copies a jar into the plugins folder, turns it on and starts it. */
    public void install(Path jar) throws IOException {
        Files.createDirectories(dir);
        Path target = dir.resolve(jar.getFileName());
        if (loaders.containsKey(target)) {
            throw new IOException(target.getFileName() + " is running; remove it and restart TAS II first");
        }
        Files.copy(jar, target, StandardCopyOption.REPLACE_EXISTING);
        String file = target.getFileName().toString();
        change(DISABLED, file, false);
        change(REMOVE, file, false);
        entries.removeIf(e -> e.jar().equals(target));
        load(target);
        fire();
    }

    /** Keeps an updated jar beside the running one until TAS II next starts. */
    void stage(Path jar) throws IOException {
        Files.copy(jar, dir.resolve(jar.getFileName() + ".new"), StandardCopyOption.REPLACE_EXISTING);
    }

    // Puts updated jars in place before any plugin is loaded.
    private void applyStaged() {
        try (DirectoryStream<Path> found = Files.newDirectoryStream(dir, "*.jar.new")) {
            for (Path p : found) {
                String name = p.getFileName().toString();
                Path jar = dir.resolve(name.substring(0, name.length() - ".new".length()));
                if (Files.exists(jar)) {
                    Files.move(p, jar, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    Files.delete(p);
                }
            }
        } catch (NoSuchFileException e) {
            // No plugins of the user's own yet.
        } catch (IOException e) {
            LOG.warn("could not update a plugin in {}", dir, e);
        }
    }

    /** Turns a plugin jar on or off, which takes effect when TAS II next starts. */
    public void setEnabled(Path jar, boolean on) {
        change(DISABLED, jar.getFileName().toString(), !on);
        status(jar, on ? "Turns on when TAS II next starts" : "Turns off when TAS II next starts", on);
    }

    /** Turns a plugin off and deletes its jar now, or when TAS II next starts if the jar is still open. */
    public void remove(Path jar) {
        String file = jar.getFileName().toString();
        if (isBundled(jar)) {
            change(DISABLED, file, true);
            status(jar, "Ships with TAS II; turned off when TAS II next starts", false);
            return;
        }
        change(DISABLED, file, true);
        try {
            Files.deleteIfExists(jar);
            change(DISABLED, file, false);
            entries.removeIf(e -> e.jar().equals(jar));
            fire();
        } catch (IOException e) {
            LOG.info("plugin {} is open, so it is deleted at the next start: {}", file, e.toString());
            change(REMOVE, file, true);
            status(jar, "Removed when TAS II next starts", false);
        }
    }

    /** Each running plugin's settings page by plugin name, for those that have one. */
    public Map<String, JComponent> preferences() {
        Map<String, JComponent> out = new java.util.LinkedHashMap<>();
        for (Plugin p : running) {
            try {
                JComponent page = p.preferences();
                if (page != null) {
                    out.put(nameOf(p, p.getClass().getSimpleName()), page);
                }
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("plugin {} preferences failed", p.getClass().getName(), e);
            }
        }
        return out;
    }

    /** Stops every running plugin and closes its jar, and is safe to call twice. */
    public void stopAll() {
        for (Plugin p : running) {
            try {
                p.stop();
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("plugin {} did not stop cleanly", p.getClass().getName(), e);
            }
        }
        running.clear();
        loaders.values().forEach(Plugins::closeQuietly);
        loaders.clear();
    }

    /** Opens a jar and finds the plugins it offers through the service loader. */
    static Found discover(Path jar) throws IOException {
        URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, Plugin.class.getClassLoader());
        try {
            return new Found(loader,
                ServiceLoader.load(Plugin.class, loader).stream().map(ServiceLoader.Provider::get).toList());
        } catch (ServiceConfigurationError | LinkageError | RuntimeException e) {
            closeQuietly(loader);
            throw new IOException(e.getMessage(), e);
        }
    }

    private void load(Path jar) {
        String file = jar.getFileName().toString();
        Found found;
        try {
            found = discover(jar);
        } catch (IOException e) {
            LOG.warn("could not load plugin {}", jar, e);
            entries.add(new Entry(jar, file, "", "", "Could not load: " + e.getMessage(), true));
            return;
        }
        if (found.plugins().isEmpty()) {
            entries.add(new Entry(jar, file, "", "", "No plugin in this jar", true));
        }
        boolean started = false;
        for (Plugin p : found.plugins()) {
            String name = nameOf(p, file);
            try {
                p.start(new PluginHost(name));
                running.add(p);
                started = true;
                entries.add(new Entry(jar, name, p.version(), p.description(), "Running", true));
                LOG.info("plugin {} {} started from {}", name, p.version(), file);
            } catch (RuntimeException | LinkageError e) {
                LOG.warn("plugin {} failed to start", name, e);
                entries.add(new Entry(jar, name, "", "", "Failed to start: " + e, true));
            }
        }
        if (started) {
            loaders.put(jar, found.loader());
        } else {
            closeQuietly(found.loader());
        }
    }

    // Deletes the jars a remove could not delete last run, and returns the ones that are still there.
    private Set<String> deletePending() {
        Set<String> pending = names(REMOVE);
        if (pending.isEmpty()) {
            return pending;
        }
        Set<String> left = new LinkedHashSet<>();
        for (String file : pending) {
            try {
                Files.deleteIfExists(dir.resolve(file));
                change(DISABLED, file, false);
            } catch (IOException e) {
                LOG.warn("could not delete removed plugin {}", file, e);
                left.add(file);
            }
        }
        settings.set(REMOVE, String.join(",", left));
        return left;
    }

    private void status(Path jar, String status, boolean on) {
        entries.replaceAll(e -> e.jar().equals(jar)
            ? new Entry(e.jar(), e.name(), e.version(), e.description(), status, on) : e);
        fire();
    }

    private static void closeQuietly(URLClassLoader loader) {
        try {
            loader.close();
        } catch (IOException e) {
            LOG.warn("could not close a plugin jar", e);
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

    private Set<String> names(String key) {
        Set<String> names = new LinkedHashSet<>(Arrays.asList(settings.get(key, "").split(",")));
        names.removeIf(String::isBlank);
        return names;
    }

    // Adds a jar's file name to a saved list or takes it out.
    private void change(String key, String file, boolean add) {
        Set<String> names = names(key);
        if (add ? names.add(file) : names.remove(file)) {
            settings.set(key, String.join(",", names));
        }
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

        @Override
        public String selfUid() {
            return app.self.uid();
        }

        @Override
        public void putCot(String xml) {
            app.store.put(MapItem.from(CotXml.parse(xml), MapItem.Origin.PLUGIN));
        }

        @Override
        public void goTo(String uid) {
            app.store.get(uid).filter(i -> i.position() != null).ifPresent(i -> {
                var g = app.activeGlobe();
                if (g != null && g.controller() != null) {
                    var c = g.controller();
                    c.flyTo(new sa.engine.CameraState(i.position().latitude(), i.position().longitude(),
                        Math.min(c.state().height(), 3000), 0, -90, c.state().fovY()), 1000);
                }
            });
        }
    }
}
