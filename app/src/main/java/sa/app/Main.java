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

/**
 * Starts the app. Options for testing and screenshots:
 * --shot FILE (save the window as PNG and quit), --size WxH, --open pane,pane, --globes 2,
 * --tab NAME, --at "lat lon height", --location "lat lon", --mesh on|off, --server host:port (plain TCP TAK Server),
 * --layers id,id (catalogue ids), --drop "lat lon" (a hostile point).
 */
public final class Main {

    private static final Logger LOG = LoggerFactory.getLogger(Main.class);

    private Main() {
    }

    public static void main(String[] argv) {
        Map<String, String> args = parse(argv);
        Product.makePrivate(Product.dataDir(), Product.cacheDir());
        Settings settings = Settings.load();
        Theme.install(Palette.TAKX);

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
        MapItemStore store = new MapItemStore();
        Comms comms = new Comms(self, store);
        sa.app.model.Drawings drawings = new sa.app.model.Drawings();
        Workspace workspace = new Workspace(engine, failure, store, self, drawings);
        MapLayers layers = new MapLayers(engine, settings);
        AppContext app = new AppContext(settings, self, store, comms, engine, layers, workspace, new DockManager(),
            drawings);
        // logout, shutdown or kill end the JVM without Quit: release the GL context first, or NVIDIA's EGL
        // crashes in its exit handlers while the render thread still holds it
        Runtime.getRuntime().addShutdownHook(new Thread(() -> release(app), "sa-shutdown"));
        if (engine != null) {
            engine.addErrorListener(app::notify);
        }

        MainFrame frame = new MainFrame(app);
        workspace.addGlobe();
        // TAKX starts on USGS imagery; this is its public equivalent
        layers.addCatalog("usgsImagery");
        if (args.containsKey("at")) {
            double[] v = Arrays.stream(args.get("at").trim().split("[ ,]+")).mapToDouble(Double::parseDouble).toArray();
            workspace.globes().forEach(g -> {
                if (g.controller() != null) {
                    g.controller().set(CameraState.lookingDown(v[0], v[1], v.length > 2 ? v[2] : 2_000_000));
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
        // last run's markers, shapes, routes and imported files come back before anything new is added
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
            // shot mode and tests ask for an exact size; there is no window manager to fight over it
            String[] size = args.get("size").split("x");
            frame.setSize(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
            frame.setLocationRelativeTo(null);
        } else {
            sa.app.ui.WindowPlacement.apply(frame, settings);
        }
        frame.setVisible(true);
        if (!shot) {
            sa.app.comms.FirewallSetup.onStart(settings, app::notify);
        }
        if (shot) {
            capture(frame, Path.of(args.get("shot")), Integer.parseInt(args.getOrDefault("wait", "8")));
        }
    }

    // waits for tiles, paints the window into an image and quits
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

    // stops networking and the globe engine; Quit runs it, then the shutdown hook again, which finds it done
    private static void release(AppContext app) {
        // the project is EDT state; save it there, but never wait long on an exit path
        java.util.concurrent.CountDownLatch saved = new java.util.concurrent.CountDownLatch(1);
        javax.swing.SwingUtilities.invokeLater(() -> {
            try {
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
