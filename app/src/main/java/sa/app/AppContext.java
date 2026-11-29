package sa.app;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.SwingUtilities;
import sa.app.comms.Comms;
import sa.app.globe.GlobePane;
import sa.app.maps.MapLayers;
import sa.app.model.MapItemStore;
import sa.app.model.Self;
import sa.app.ui.Workspace;
import sa.app.ui.dock.DockManager;
import sa.engine.GlobeEngine;

/** The application's shared parts, handed to panes and dialogs. */
public final class AppContext {

    public record Note(Instant at, String text) {
    }

    public final Settings settings;
    public final Self self;
    public final sa.app.gps.GpsService gps;
    public final sa.app.plugins.Plugins plugins;
    public final MapItemStore store;
    public final Comms comms;
    // Our shared DP1 to DP3 pointers.
    public final sa.app.comms.DigitalPointers pointers;
    // Markers moving on a heading or along a route.
    public final sa.app.model.Drifters drifters;
    public final GlobeEngine engine;
    public final MapLayers layers;
    public final Workspace workspace;
    public final DockManager docks;
    // Shapes and measure lines shared by both globes.
    public final sa.app.model.Drawings drawings;
    // Imported KML and KMZ files.
    public final sa.app.model.FileOverlays files = new sa.app.model.FileOverlays();
    // Saves and loads the map's items between runs.
    public final ProjectFiles projects;
    // Ground height lookups for the Elev readout.
    public final sa.app.maps.Elevation elevation = new sa.app.maps.Elevation(Product.cacheDir().resolve("elevation"));
    // Local terrain server for the globes, or null if it failed to start.
    public final sa.app.maps.TerrainServer terrain = startTerrain(elevation);
    private final List<Note> notes = new ArrayList<>();
    private final List<Runnable> noteListeners = new CopyOnWriteArrayList<>();

    public AppContext(Settings settings, Self self, MapItemStore store, Comms comms, GlobeEngine engine,
                      MapLayers layers, Workspace workspace, DockManager docks, sa.app.model.Drawings drawings) {
        this.settings = settings;
        this.self = self;
        this.gps = new sa.app.gps.GpsService(settings, self);
        this.store = store;
        this.comms = comms;
        this.pointers = new sa.app.comms.DigitalPointers(comms::identity, comms::publish, store);
        this.drifters = new sa.app.model.Drifters(store);
        this.engine = engine;
        this.layers = layers;
        this.workspace = workspace;
        this.docks = docks;
        this.drawings = drawings;
        this.projects = new ProjectFiles(this, settings);
        this.plugins = new sa.app.plugins.Plugins(this, Product.dataDir().resolve("plugins"));
    }

    private static sa.app.maps.TerrainServer startTerrain(sa.app.maps.Elevation e) {
        try {
            return new sa.app.maps.TerrainServer(e);
        } catch (java.io.IOException ex) {
            org.slf4j.LoggerFactory.getLogger(AppContext.class).warn("terrain server did not start", ex);
            return null;
        }
    }

    public GlobePane activeGlobe() {
        return workspace.active();
    }

    /** Adds a notification from any thread. */
    public void notify(String text) {
        SwingUtilities.invokeLater(() -> {
            notes.add(0, new Note(Instant.now(), text));
            if (notes.size() > 500) {
                notes.remove(notes.size() - 1);
            }
            noteListeners.forEach(Runnable::run);
        });
    }

    public List<Note> notes() {
        return List.copyOf(notes);
    }

    public void clearNotes() {
        notes.clear();
        noteListeners.forEach(Runnable::run);
    }

    public void addNoteListener(Runnable r) {
        noteListeners.add(r);
    }
}
