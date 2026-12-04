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

    /** How a notification looks, by its color. */
    public enum NoteType { INFO, SUCCESS, WARNING, ERROR }

    /** A notification, with the uid of the map item it is about or null. */
    public record Note(Instant at, String text, String uid, NoteType type) {
    }

    // Notifications, warnings and errors, shown in the System Messages console.
    public static final SystemMessages SYSTEM = new SystemMessages();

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
    /** Items picked together with the MultiSelector. */
    public final sa.app.model.MultiSelection multi = new sa.app.model.MultiSelection();
    // Saves and loads the map's items between runs.
    public final ProjectFiles projects;
    // Ground height lookups for the Elev readout.
    public final sa.app.maps.Elevation elevation = new sa.app.maps.Elevation(Product.cacheDir().resolve("elevation"));
    // DTED the user loaded, which takes the place of downloaded heights where it covers.
    public final sa.app.maps.ElevationFiles elevationFiles = new sa.app.maps.ElevationFiles();
    // Serves the map tiles TAS II makes itself, or null if it failed to start.
    public final sa.app.maps.TileServer tiles = startTiles();
    // Pictures the user laid on the map with Maps ▸ Image.
    public final sa.app.maps.ImageOverlays imageOverlays = new sa.app.maps.ImageOverlays(this);
    // Local terrain server for the globes, or null if it failed to start.
    public final sa.app.maps.TerrainServer terrain = startTerrain(elevation);
    // Map data behind the borders now showing, or null when they are hidden.
    private sa.core.tiles.PmTiles shownBorders;
    private final List<Note> notes = new ArrayList<>();
    private final List<Runnable> noteListeners = new CopyOnWriteArrayList<>();
    // Map items whose notifications are turned off with Deactivate.
    private final java.util.Set<String> quiet = java.util.concurrent.ConcurrentHashMap.newKeySet();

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
        this.elevation.setLocal(elevationFiles);
        this.plugins = new sa.app.plugins.Plugins(this, Product.dataDir().resolve("plugins"));
    }

    private static sa.app.maps.TileServer startTiles() {
        try {
            return new sa.app.maps.TileServer();
        } catch (java.io.IOException ex) {
            org.slf4j.LoggerFactory.getLogger(AppContext.class).warn("tile server did not start", ex);
            return null;
        }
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

    /** Shows or hides the country and state borders to match the Maps pane. */
    public void updateBorders() {
        sa.core.tiles.PmTiles data = sa.app.globe.Widgets.on(sa.app.globe.Widgets.Tool.BORDERS)
            ? sa.app.maps.MapData.tiles() : null;
        if (tiles == null || data == shownBorders) {
            return;
        }
        shownBorders = data;
        layers.setBorders(data == null ? null : new sa.engine.ImagerySource.UrlTemplate("Borders",
            tiles.register("borders", new sa.app.maps.BorderOverlay(data)), java.util.Map.of(), 0,
            sa.app.maps.BorderOverlay.MAX_LEVEL, 256, false, "", 0));
    }

    /** Adds a notification from any thread. */
    public void notify(String text) {
        notify(text, null);
    }

    /** Adds a notification about one map item from any thread, unless that item has been made quiet. */
    public void notify(String text, String uid) {
        notify(text, uid, NoteType.INFO);
    }

    /** Adds a notification of a given look about one map item from any thread, unless that item is quiet. */
    public void notify(String text, String uid, NoteType type) {
        SwingUtilities.invokeLater(() -> {
            if (uid != null && quiet.contains(uid)) {
                return;
            }
            notes.add(0, new Note(Instant.now(), text, uid, type));
            if (notes.size() > 500) {
                notes.remove(notes.size() - 1);
            }
            noteListeners.forEach(Runnable::run);
            SYSTEM.add(switch (type) {
                case ERROR -> SystemMessages.Level.ERROR;
                case WARNING -> SystemMessages.Level.WARN;
                default -> SystemMessages.Level.INFO;
            }, text);
        });
    }

    public List<Note> notes() {
        return List.copyOf(notes);
    }

    public void clearNotes() {
        notes.clear();
        noteListeners.forEach(Runnable::run);
    }

    /** Removes the notifications about one map item, and says how many went. */
    public int clearNotes(String uid) {
        int before = notes.size();
        notes.removeIf(n -> uid.equals(n.uid()));
        noteListeners.forEach(Runnable::run);
        return before - notes.size();
    }

    /** Stops or restarts notifications about one map item, and says whether it is now quiet. */
    public boolean toggleQuiet(String uid) {
        boolean nowQuiet = quiet.add(uid) || !quiet.remove(uid);
        return nowQuiet;
    }

    public void addNoteListener(Runnable r) {
        noteListeners.add(r);
    }
}
