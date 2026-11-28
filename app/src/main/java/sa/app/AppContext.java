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
    public final MapItemStore store;
    public final Comms comms;
    public final GlobeEngine engine;
    public final MapLayers layers;
    public final Workspace workspace;
    public final DockManager docks;
    // shapes and measure lines drawn on the globes; shared so both globes show the same drawings
    public final sa.app.model.Drawings drawings;
    // KML and KMZ files imported onto the map, for Overlays ▸ File Overlays
    public final sa.app.model.FileOverlays files = new sa.app.model.FileOverlays();
    // the project file the map's own and imported items live in between runs
    public final ProjectFiles projects;
    // ground height under the pointer for every globe's readout, from cached terrain tiles
    public final sa.app.maps.Elevation elevation = new sa.app.maps.Elevation(Product.cacheDir().resolve("elevation"));
    // 3D terrain built from the same heights, for the globes' default surface; null if it could not start
    public final sa.app.maps.TerrainServer terrain = startTerrain(elevation);
    private final List<Note> notes = new ArrayList<>();
    private final List<Runnable> noteListeners = new CopyOnWriteArrayList<>();

    public AppContext(Settings settings, Self self, MapItemStore store, Comms comms, GlobeEngine engine,
                      MapLayers layers, Workspace workspace, DockManager docks, sa.app.model.Drawings drawings) {
        this.settings = settings;
        this.self = self;
        this.store = store;
        this.comms = comms;
        this.engine = engine;
        this.layers = layers;
        this.workspace = workspace;
        this.docks = docks;
        this.drawings = drawings;
        this.projects = new ProjectFiles(this, settings);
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

    /** Adds a notification; safe from any thread. */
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
