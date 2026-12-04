package sa.app;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.comms.Comms;
import sa.app.globe.Widgets;
import sa.app.maps.MapLayers;
import sa.app.model.MapItemStore;
import sa.app.model.Self;
import sa.app.ui.Palette;
import sa.app.ui.Theme;
import sa.app.ui.Workspace;
import sa.app.ui.dock.DockManager;
import sa.core.coord.CoordParser;
import sa.engine.CameraState;
import sa.engine.EngineException;
import sa.engine.GlobeEngine;

/** Entry point that reads the command line and opens the main window. */
public final class Main {

    private static final Logger LOG = LoggerFactory.getLogger(Main.class);

    private Main() {
    }

    public static void main(String[] argv) {
        AppContext.SYSTEM.captureStandardError();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> LOG.error("unexpected error on {}", t.getName(), e));
        Map<String, String> args = parse(argv);
        Product.clearCacheIfAsked();
        Product.makePrivate(Product.dataDir(), Product.cacheDir());
        Settings settings = Settings.load();
        sa.engine.gl.XWindows.allowFrameless();
        Theme.install(Palette.TAKX);
        // Standard detail lets each imagery texel cover two screen pixels, halving the data for a softer map.
        if (System.getProperty("sa.imagery.sse") == null) {
            System.setProperty("sa.imagery.sse", "standard".equals(settings.get(Settings.MAP_DETAIL, "sharp")) ? "2.0" : "1.0");
        }

        GlobeEngine engine = null;
        String failure = null;
        try {
            engine = GlobeEngine.start(Product.cacheDir().resolve("tiles.sqlite"), Product.userAgent());
        } catch (EngineException e) {
            failure = e.getMessage();
            LOG.error("globe unavailable", e);
        }
        GlobeEngine finalEngine = engine;
        String finalFailure = failure;
        SwingUtilities.invokeLater(() -> start(settings, finalEngine, finalFailure, args));
    }

    private static void start(Settings settings, GlobeEngine engine, String failure, Map<String, String> args) {
        Self self = new Self(settings.get(Settings.UID, ""), settings.get(Settings.CALLSIGN, ""),
            settings.get(Settings.TEAM, "Cyan"), settings.get(Settings.ROLE, "Team Member"));
        self.setProfile(settings.get(Settings.SELF_TYPE, ""), settings.get(Settings.EMAIL, ""),
            settings.get(Settings.URN, ""));
        MapItemStore store = new MapItemStore();
        Comms comms = new Comms(self, store);
        sa.app.model.Drawings drawings = new sa.app.model.Drawings();
        Workspace workspace = new Workspace(engine, failure, store, self, drawings);
        MapLayers layers = new MapLayers(engine, settings);
        AppContext app = new AppContext(settings, self, store, comms, engine, layers, workspace, new DockManager(),
            drawings);
        // Releases the GL context on shutdown so NVIDIA's EGL does not crash on exit.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> release(app), "sa-shutdown"));
        if (engine != null) {
            engine.addErrorListener(text -> AppContext.SYSTEM.add(SystemMessages.Level.ERROR, text));
        }

        MainFrame frame = new MainFrame(app);
        sa.app.ui.Touch.install();
        workspace.addGlobe();
        // Default basemap.
        layers.addCatalog("usgsImagery");
        if (args.containsKey("at")) {
            double[] v = Arrays.stream(args.get("at").trim().split("[ ,]+")).mapToDouble(Double::parseDouble).toArray();
            workspace.globes().forEach(g -> {
                if (g.controller() != null) {
                    CameraState down = CameraState.lookingDown(v[0], v[1], v.length > 2 ? v[2] : 2_000_000);
                    // Optional heading and pitch after the height.
                    g.controller().set(v.length > 4 ? new CameraState(v[0], v[1], down.height(), v[3], v[4],
                        down.fovY()) : down);
                }
            });
        }
        if (args.containsKey("location")) {
            self.setManualPosition(CoordParser.parse(args.get("location")));
        }
        int globes = Integer.parseInt(args.getOrDefault("globes", "1"));
        for (int i = 1; i < globes; i++) {
            workspace.addGlobe();
        }
        for (String id : args.getOrDefault("layers", "").split(",")) {
            if (!id.isBlank()) {
                layers.addCatalog(id.trim());
            }
        }
        // Restores the last project before adding anything new.
        if (app.terrain != null) {
            layers.setTerrainUrl(app.terrain.layerUrl());
        }
        layers.restoreSurface();
        app.projects.loadCurrent();
        if (args.containsKey("drop")) {
            sa.app.panes.PointDropperPane.drop(app, sa.core.cot.Affiliation.HOSTILE, "",
                CoordParser.parse(args.get("drop")));
        }
        for (String pane : args.getOrDefault("open", "").split(",")) {
            if (!pane.isBlank()) {
                app.docks.setOpen(pane.trim(), true);
            }
        }
        if (args.containsKey("import")) {
            sa.app.maps.FileImport.open(null, app, List.of(java.nio.file.Path.of(args.get("import"))));
        }
        if (args.containsKey("tab")) {
            frame.ribbon().select(args.get("tab"));
        }
        boolean shot = args.containsKey("shot");
        for (Widgets.Tool t : List.of(Widgets.Tool.BORDERS, Widgets.Tool.PLACE_NAMES)) {
            Widgets.set(t, settings.getBool("overlay." + t.name(), true));
        }
        Widgets.addListener(() -> {
            for (Widgets.Tool t : List.of(Widgets.Tool.BORDERS, Widgets.Tool.PLACE_NAMES)) {
                settings.set("overlay." + t.name(), Boolean.toString(Widgets.on(t)));
            }
            app.updateBorders();
        });
        sa.app.maps.MapData.start(!shot, () -> SwingUtilities.invokeLater(() -> {
            app.updateBorders();
            workspace.globes().forEach(java.awt.Component::repaint);
        }));
        // Screenshots stay off GPS unless a source is named for the run.
        if (args.containsKey("gps")) {
            app.gps.override(args.get("gps"));
        }
        if (!shot || args.containsKey("gps")) {
            app.gps.start();
        }
        boolean mesh = args.containsKey("mesh") ? "on".equals(args.get("mesh"))
            : !shot && settings.getBool(Settings.MESH_ENABLED, true);
        comms.setMeshEnabled(mesh);
        sa.app.panes.ConnectionsPane.restore(app);
        if (args.containsKey("server")) {
            String[] hp = args.get("server").split(":");
            comms.addServer(new sa.net.TakServerConnection.Config(hp[0], hp[0], Integer.parseInt(hp[1]), false,
                null, null, null, null));
        }

        if (args.containsKey("size")) {
            // Fixed window size for screenshots and tests.
            String[] size = args.get("size").split("x");
            frame.setSize(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            frame.setLocationRelativeTo(null);
        } else {
            sa.app.ui.WindowPlacement.apply(frame, settings);
        }
        frame.setVisible(true);
        javax.swing.SwingUtilities.invokeLater(() -> app.plugins.loadAll(frame.ribbon()));
        if (!shot) {
            javax.swing.SwingUtilities.invokeLater(() ->
                sa.app.plugins.PluginStore.atLaunch(app.plugins, settings));
            sa.app.comms.FirewallSetup.onStart(settings, app::notify);
            sa.app.update.Updater.atLaunch(Product.VERSION, Product.userAgent(), Product.dataDir(), app::notify,
                frame::quit);
        }
        if (shot) {
            capture(frame, Path.of(args.get("shot")), Integer.parseInt(args.getOrDefault("wait", "8")));
        }
    }

    // Saves a screenshot of the window after a delay, then quits.
    private static void capture(MainFrame frame, Path out, int seconds) {
        Timer t = new Timer(seconds * 1000, e -> {
            BufferedImage img = new BufferedImage(frame.getRootPane().getWidth(), frame.getRootPane().getHeight(),
                BufferedImage.TYPE_INT_RGB);
            frame.getRootPane().paint(img.getGraphics());
            try {
                if (out.getParent() != null) {
                    Files.createDirectories(out.getParent());
                }
                ImageIO.write(img, "png", out.toFile());
                LOG.info("screenshot saved to {}", out.toAbsolutePath());
            } catch (java.io.IOException ex) {
                LOG.error("screenshot failed", ex);
            }
            frame.quit();
        });
        t.setRepeats(false);
        t.start();
    }

    static void shutdown(AppContext app) {
        Thread exit = new Thread(() -> {
            try {
                release(app);
            } finally {
                System.exit(0);
            }
        }, "sa-exit");
        exit.start();
    }

    // Stops networking and the globe engine, and is safe to call twice.
    private static void release(AppContext app) {
        // Saves the project on the EDT without waiting long during exit.
        java.util.concurrent.CountDownLatch saved = new java.util.concurrent.CountDownLatch(1);
        javax.swing.SwingUtilities.invokeLater(() -> {
            try {
                app.plugins.stopAll();
                try {
                    app.pointers.removeAll();
                } catch (RuntimeException e) {
                    LOG.warn("could not take the digital pointers down", e);
                }
                app.projects.saveNow();
            } finally {
                saved.countDown();
            }
        });
        try {
            saved.await(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        app.comms.close();
        if (app.terrain != null) {
            app.terrain.close();
        }
        if (app.engine != null) {
            app.engine.close();
        }
    }

    static Map<String, String> parse(String[] argv) {
        Map<String, String> m = new HashMap<>();
        List<String> list = Arrays.asList(argv);
        for (int i = 0; i < list.size(); i++) {
            String a = list.get(i);
            if (a.startsWith("--")) {
                String key = a.substring(2);
                String value = i + 1 < list.size() && !list.get(i + 1).startsWith("--") ? list.get(++i) : "true";
                m.put(key, value);
            }
        }
        return m;
    }
}
