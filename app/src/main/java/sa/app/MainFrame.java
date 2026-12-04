package sa.app;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import sa.app.dialogs.AddLayerDialog;
import sa.app.dialogs.GoToDialog;
import sa.app.globe.CameraController;
import sa.app.globe.DrawnShapes;
import sa.app.globe.GlobePane;
import sa.app.model.Drawings;
import sa.app.model.MapItem;
import sa.app.panes.AlertPane;
import sa.app.panes.ChatsPane;
import sa.app.panes.CitySearchPane;
import sa.app.panes.ConnectionsPane;
import sa.app.panes.ContactsPane;
import sa.app.panes.MapsPane;
import sa.app.panes.NotificationsPane;
import sa.app.panes.OverlaysPane;
import sa.app.panes.PointDropperPane;
import sa.app.panes.PropertiesPane;
import sa.app.panes.SettingsPane;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.StatusBar;
import sa.app.ui.Theme;
import sa.app.ui.dock.Pane;
import sa.app.ui.ribbon.Ribbon;
import sa.core.coord.CoordFormat;
import sa.core.coord.CoordParser;
import sa.core.cot.Affiliation;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.XmlElement;
import sa.core.geo.GeoPoint;
import sa.engine.CameraState;
import sa.net.MeshTransport;
import sa.net.TakServerConnection;

/** Main window with the ribbon, docked panes, globe workspace and status bar. */
public final class MainFrame extends JFrame {

    private static final String LATER = PaneKit.LATER;
    private static final String HELP_URL = "https://github.com/TeamAssessmentSoftware/TAS-II#readme";
    private static final String ISSUE_URL = "https://github.com/TeamAssessmentSoftware/TAS-II/issues/new";
    private boolean fullscreen;
    private static final String KML_IMPORT = "Import a KML or KMZ file as an overlay; you can also drop one on a globe";
    private static final String KML_EXPORT = "Save everything shown on the map as a KML or KMZ file";
    private static final String DP_TIP = "Pointer everyone on the network sees: click the globe to move it, click again"
        + " to lock it, right click to remove it";
    // TAKX's new shapes are a blue border and cyan fill at 70 percent opacity.
    private static final Color SHAPE_COLOR = new Color(0, 0, 255, 179);
    private static final Color SHAPE_FILL = new Color(0, 255, 255, 179);
    private static final Color MEASURE_COLOR = new Color(0xFF0000);

    private final AppContext app;
    private final Ribbon ribbon;
    private final StatusBar status;
    // Item each globe is following, keyed by globe.
    private final Map<GlobePane, String> following = new HashMap<>();
    // Items marked Keep In View from their menus, in the order marked.
    private final java.util.Set<String> keepMarked = new java.util.LinkedHashSet<>();
    // The handler Dynamic Measure armed last, so a second click on its button stops it.
    private java.util.function.Consumer<List<GeoPoint>> dynamicMeasure;
    // The click handler each follow tool armed last, keyed by tool.
    private final Map<String, java.util.function.Consumer<GeoPoint>> follows = new HashMap<>();
    // Next number for each default shape name.
    private final java.util.Map<String, Integer> shapeCounts = new java.util.HashMap<>();

    public MainFrame(AppContext app) {
        super(Product.NAME);
        this.app = app;
        // Shows the open project's name in the title.
        app.projects.onName(n -> setTitle(Product.NAME + " - " + n));
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(900, 560));
        // Window icon in several sizes.
        setIconImages(List.of(16, 32, 48, 64, 128, 256).stream()
            .map(n -> new javax.swing.ImageIcon(MainFrame.class.getResource("logo/logo-" + n + ".png")).getImage())
            .toList());

        status = new StatusBar(CoordFormat.valueOf(app.settings.get(Settings.COORD_FORMAT, "MGRS")), f -> {
            app.settings.set(Settings.COORD_FORMAT, f.name());
            app.workspace.globes().forEach(g -> g.setCoordFormat(f));
        }, () -> app.docks.setOpen("systemmessages", true), () -> app.docks.setOpen("takserver", true));
        AppContext.SYSTEM.addListener(() -> SwingUtilities.invokeLater(
            () -> status.setMessageCount(AppContext.SYSTEM.count())));
        sa.app.globe.ItemGraphics.showShapeLabels = app.settings.getBool(Settings.SHOW_SHAPE_LABELS, false);
        GlobePane.setCenterOnClick(app.settings.getBool(Settings.RADIAL_CENTER, true));
        sa.app.panes.SettingsPane.applyReporting(app);
        sa.app.panes.SettingsPane.applyTracks(app);
        sa.app.panes.SettingsPane.applyUnits(app);
        sa.app.panes.SettingsPane.applyControl(app);
        sa.app.panes.SettingsPane.applyTools(app);
        sa.app.panes.SettingsPane.applyNetwork(app).forEach(line -> app.notify("Cannot open " + line));
        app.comms.addTrafficListener(status::blink);
        // Shows incoming emergencies as red notifications.
        app.comms.addAlertListener((uid, text) -> app.notify(text, uid, AppContext.NoteType.ERROR));
        sa.app.maps.ElevationTools.restore(app);
        sa.app.maps.ImageryFiles.restore(app);
        sa.app.maps.ModelFiles.restore(app);
        app.imageOverlays.restore();
        app.projects.onBanner((text, argb) -> {
            GlobePane.setProjectBanner(text, argb == null ? null : new Color(argb, true));
            app.workspace.globes().forEach(GlobePane::repaint);
        });

        registerPanes();
        ribbon = new Ribbon(Ribbon.appMenuButton(this::appMenu), null);
        buildRibbon();
        app.docks.addListener((id, open) -> ribbon.setLit(id, open));

        app.workspace.onGlobe(g -> g.setElevation(app.elevation));
        // Keeps the camera above the terrain.
        app.workspace.onGlobe(g -> {
            if (g.controller() != null) {
                // Heights match the terrain mesh, which holds water at sea level.
                g.controller().setGround((lat, lon) -> app.layers.hasTerrain() ? app.elevation.ground(lat, lon, true) : 0);
                g.setSurface((lat, lon) -> app.layers.hasTerrain() ? app.elevation.ground(lat, lon, false) : 0);
                // Rechecks the camera once per burst of arriving heights.
                java.util.concurrent.atomic.AtomicBoolean due = new java.util.concurrent.atomic.AtomicBoolean();
                app.elevation.addListener(() -> {
                    if (due.compareAndSet(false, true)) {
                        javax.swing.SwingUtilities.invokeLater(() -> {
                            due.set(false);
                            g.controller().refresh();
                        });
                    }
                });
            }
        });
        app.workspace.onGlobe(g -> {
            g.setCoordFormat(status.format());
            g.setRadialHandler(new GlobePane.RadialHandler() {
                @Override
                public void act(String action, MapItem item, GlobePane globe) {
                    radial(action, item, globe);
                }

                @Override
                public boolean hasAlarms(MapItem item) {
                    return app.notes().stream().anyMatch(n -> item.uid().equals(n.uid()));
                }
            });
            if (g.view() != null) {
                app.layers.attach(g);
            }
        });
        app.workspace.onChange(() -> {
            boolean two = app.workspace.globes().size() > 1;
            ribbon.setEnabled("newglobe", !two);
            GlobePane a = app.activeGlobe();
            ribbon.setLit("navlock", a != null && a.controller() != null && a.controller().isLocked());
        });
        app.comms.addStatusListener(this::updateNetwork);
        new Timer(1000, e -> followTick()).start();

        JPanel center = new JPanel(new BorderLayout());
        center.add(app.docks.side(Pane.Side.LEFT), BorderLayout.WEST);
        center.add(app.workspace, BorderLayout.CENTER);
        // Imports KML and KMZ files dropped on a globe.
        sa.app.maps.FileImport.acceptDrops(app.workspace, app);
        center.add(app.docks.side(Pane.Side.RIGHT), BorderLayout.EAST);
        center.add(app.docks.side(Pane.Side.BOTTOM), BorderLayout.SOUTH);

        app.workspace.onGlobe(g -> {
            g.setFullscreenHandler(this::toggleFullscreen);
            g.setFullscreen(fullscreen);
        });
        // F11 toggles fullscreen before any field can take the key.
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            if (e.getID() == java.awt.event.KeyEvent.KEY_PRESSED && e.getKeyCode() == java.awt.event.KeyEvent.VK_F11
                && javax.swing.SwingUtilities.getWindowAncestor(e.getComponent()) == this) {
                toggleFullscreen();
                return true;
            }
            return e.getID() == java.awt.event.KeyEvent.KEY_PRESSED
                && javax.swing.SwingUtilities.getWindowAncestor(e.getComponent()) == this && moveFocus(e);
        });
        getRootPane().registerKeyboardAction(e -> {
            if (fullscreen) {
                toggleFullscreen();
            }
        }, javax.swing.KeyStroke.getKeyStroke("ESCAPE"), javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        // Ctrl+E and Ctrl+M act on the focused panel, or on the workspace when no panel has the focus.
        getRootPane().registerKeyboardAction(e -> {
            if (!app.docks.toggleDetachedFor(getFocusOwner())) {
                app.workspace.toggleDetachedActive();
            }
        }, sa.app.ui.dock.DockManager.DETACH_KEY, javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> {
            if (!app.docks.toggleEnlargedFor(getFocusOwner())) {
                app.workspace.toggleEnlargedActive();
            }
        }, sa.app.ui.dock.DockManager.ENLARGE_KEY, javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        app.workspace.onEnlarge(app.docks::setCollapsed);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.palette().chrome());
        root.add(ribbon, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);
        setContentPane(root);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (sa.app.dialogs.Confirm.quit(MainFrame.this)) {
                    quit();
                }
            }
        });
        updateNetwork();
    }

    public Ribbon ribbon() {
        return ribbon;
    }

    // Registers every pane in its default dock.
    private void registerPanes() {
        reg("overlays", "Overlays", "layers", Pane.Side.LEFT, true, () -> OverlaysPane.create(app));
        reg("maps", "Maps", "map", Pane.Side.LEFT, true, () -> MapsPane.create(app));
        reg("multiselector", "MultiSelector Tool", "lasso_select", Pane.Side.LEFT, true,
            () -> sa.app.panes.MultiSelectorPane.create(app));
        reg("citysearch", "City Search", "search", Pane.Side.LEFT, false, () -> CitySearchPane.create(app));
        reg("devices", "Devices", "mobile", Pane.Side.LEFT, false, () -> sa.app.panes.DevicesPane.create(app));
        reg("files", "Files", "file_copy", Pane.Side.LEFT, false, () -> sa.app.panes.FilesPane.files(app));
        reg("sensorfeeds", "Sensor Feeds", "router", Pane.Side.LEFT, false, () -> sa.app.panes.SensorFeedsPane.create(app));
        reg("media", "Media", "photo_library", Pane.Side.LEFT, false, () -> sa.app.panes.FilesPane.media(app));
        reg("settings", "Settings", "settings", Pane.Side.LEFT, false, () -> SettingsPane.create(app));
        reg("plugins", "Plugins", "extension", Pane.Side.LEFT, false, () -> sa.app.plugins.PluginsPane.create(app));
        reg("favorites", "Favorites", "stars", Pane.Side.LEFT, false, () -> sa.app.panes.FavoritesPane.create(app));
        reg("takserver", "TAK Server", "shield", Pane.Side.RIGHT, true, () -> ConnectionsPane.create(app));
        reg("contacts", "Contacts", "groups", Pane.Side.RIGHT, true, () -> ContactsPane.create(app));
        reg("elevation", "Elevation Tools", "landscape", Pane.Side.RIGHT, false,
            () -> sa.app.panes.ElevationToolsPane.create(app));
        reg("alert", "ALERT", "warning", Pane.Side.RIGHT, false, () -> AlertPane.create(app));
        reg("pointdropper", "Point Dropper", "add_location_alt", Pane.Side.RIGHT, false, () -> PointDropperPane.create(app));
        reg("routes", "Routes", "route", Pane.Side.RIGHT, false, () -> sa.app.panes.RoutesPane.create(app));
        reg("bloodhound", "Bloodhound", "sound_detection_dog_barking", Pane.Side.RIGHT, false, () -> sa.app.panes.BloodhoundPane.create(app));
        reg("drifter", "Drifter", "architecture", Pane.Side.RIGHT, false, () -> sa.app.panes.DrifterPane.create(app));
        reg("terraindiscovery", "Terrain Discovery", "landscape_fill", Pane.Side.RIGHT, false,
            () -> sa.app.maps.ElevationTools.discovery(app));
        reg(sa.app.maps.ImageOverlays.PANE, "Image Overlay", "image", Pane.Side.RIGHT, false,
            () -> app.imageOverlays.pane(this));
        reg(sa.app.maps.MapSetBuilder.PANE, "Map Set Builder", "map_search", Pane.Side.RIGHT, false,
            () -> sa.app.maps.MapSetBuilder.pane(app, this));
        reg("chats", "Chats", "chat_bubble", Pane.Side.RIGHT, false, () -> ChatsPane.create(app));
        reg("properties", "Properties", "settings", Pane.Side.RIGHT, true, () -> PropertiesPane.create(app));
        reg("datapackages", "Data Packages", "inventory_2", Pane.Side.RIGHT, false,
            () -> sa.app.panes.DataPackagesPane.create(app));
        reg("datasync", "Data Sync", "sync", Pane.Side.RIGHT, false, () -> sa.app.panes.DataSyncPane.create(app));
        reg("2525", "2525", "military_tech", Pane.Side.RIGHT, false, () -> sa.app.panes.SymbolPane.create(app));
        reg("tracks", "Tracks", "conversion_path", Pane.Side.RIGHT, false, () -> sa.app.panes.TracksPane.create(app));
        reg("notifications", "Notifications", "notifications", Pane.Side.RIGHT, false,
            () -> NotificationsPane.create(app));
        reg("systemmessages", "System Messages", "terminal", Pane.Side.BOTTOM, false,
            () -> sa.app.panes.SystemMessagesPane.create(app));
        reg("playback", "Playback", "history", Pane.Side.BOTTOM, false, () -> sa.app.panes.PlaybackPane.create(app));
    }

    private void reg(String id, String title, String icon, Pane.Side side, boolean flap,
                     java.util.function.Supplier<javax.swing.JComponent> content) {
        app.docks.register(new Pane(id, title, icon, side, content), flap);
    }

    // Builds the ribbon tabs and buttons.
    private void buildRibbon() {
        ribbon.tab("Home")
            .split("navlock", "Navigation Lock", "nav_lock", "Lock the globe to prevent inadvertent navigation",
                this::toggleNavLock, this::navLockMenu)
            .button("newglobe", "New Workspace", "globe_add", "Open Workspace 2 beside Workspace 1", app.workspace::addGlobe)
            .separator()
            .toggle("overlays", "Overlays", "layers", "View a list of the items on the globe",
                on -> app.docks.setOpen("overlays", on))
            .split("maps", "Maps & Favorites", "map", "View and manage map layers and favorites",
                () -> app.docks.toggle("maps"), this::mapsMenu)
            .toggle("elevation", "Elevation Tools", "landscape", "Elevation Tools", on -> app.docks.setOpen("elevation", on))
            .split("select", "Select", "lasso_select", "Select a group of map features to operate on",
                () -> selectArea(Drawings.Kind.RECTANGLE, false), this::selectMenu)
            .separator()
            .toggle("alert", "ALERT", "warning", "Broadcast an emergency alert", on -> app.docks.setOpen("alert", on))
            .separator()
            .toggle("pointdropper", "Point Dropper", "add_location_alt", "Add points by clicking or by typing a position",
                on -> app.docks.setOpen("pointdropper", on))
            .button("drawtools", "Drawing Tools", "shapes", "Select the Draw tab", () -> ribbon.select("Draw"))
            .toggle("routes", "Routes", "route", "View and create routes", on -> app.docks.setOpen("routes", on))
            .button("goto", "Go to Location", "captive_portal", "Enter coordinates and go to a location (Ctrl+F)",
                () -> GoToDialog.show(this, app))
            .toggle("citysearch", "City Search", "search", "Search for city locations on the globe",
                on -> app.docks.setOpen("citysearch", on))
            .separator()
            .toggle("chats", "Chats", "chat_bubble", "The latest message from each conversation",
                on -> app.docks.setOpen("chats", on))
            .toggle("contacts", "Contacts", "groups", "TAK users on the mesh and servers",
                on -> app.docks.setOpen("contacts", on))
            .toggle("playback", "Playback", "history", "Review device locations over time",
                on -> app.docks.setOpen("playback", on))
            .toggle("devices", "Devices", "mobile", "Devices installed and on the globe", on -> app.docks.setOpen("devices", on))
            .toggle("files", "Files", "file_copy", "Files attached to this project", on -> app.docks.setOpen("files", on))
            .toggle("properties", "Properties", "settings", "View and edit the selected item",
                on -> app.docks.setOpen("properties", on))
            .separator()
            .toggle("sensorfeeds", "Sensor Feeds", "router", "Video and sensor feeds", on -> app.docks.setOpen("sensorfeeds", on))
            .toggle("media", "Media", "photo_library", "Audio, video and image data", on -> app.docks.setOpen("media", on))
            .toggle("takserver", "TAK Server", "shield", "View and manage your TAK Server connections",
                on -> app.docks.setOpen("takserver", on))
            .toggle("datapackages", "Data Packages", "inventory_2", "View and manage your Data Packages",
                on -> app.docks.setOpen("datapackages", on))
            .toggle("datasync", "Data Sync", "sync", "View and subscribe to Data Feeds", on -> app.docks.setOpen("datasync", on))
            .toggle("2525", "2525", "military_tech", "View 2525 symbols and add them to the globe",
                on -> app.docks.setOpen("2525", on))
            .toggle("tracks", "Tracks", "conversion_path", "Breadcrumb tracks", on -> app.docks.setOpen("tracks", on))
            .toggle("notifications", "Notifications", "notifications", "View the notification message history",
                on -> app.docks.setOpen("notifications", on))
            .toggle("systemmessages", "System Messages", "terminal", "View the System Messages panel",
                on -> app.docks.setOpen("systemmessages", on));

        ribbon.tab("Maps")
            .button("connectimagery", "Connect to Imagery Server", "cloud_download", "Add an XYZ, WMS, WMTS, TMS or 3D Tiles server",
                () -> AddLayerDialog.show(this, app))
            .button("imageryfiles", "Load Imagery Files", "image", "Load GeoTIFF, MBTiles or GeoPackage imagery as map"
                + " layers", () -> sa.app.maps.ImageryFiles.load(this, app))
            .button("modelfiles", "Load Model Files", "folder_open", "Load 3D models: 3D Tiles, or OBJ placed by Pix4D or"
                + " ContextCapture", () -> sa.app.maps.ModelFiles.load(this, app))
            .separator()
            .button("elevationfiles", "Load Elevation Files", "landscape", "Load DTED files or a folder of them for"
                + " 3D terrain and heights", () -> sa.app.maps.ElevationTools.load(this, app))
            .separator()
            .button("image", "Image", "image", "Lay a picture on the map and move, stretch or turn it to fit",
                () -> app.imageOverlays.open(this))
            .split("kmlimport", "KML/KMZ Import", "call_received", KML_IMPORT, () -> sa.app.maps.FileImport.choose(this, app),
                this::kmlMenu)
            .button("kmlexport", "KML/KMZ Export", "open_in_new", KML_EXPORT, () -> sa.app.maps.FileImport.export(this, app))
            .button("shp", "SHP", "description", "Import a shapefile as an overlay", () -> sa.app.maps.FileImport.choose(this, app, "SHP"))
            .button("mapset", "Map Set Builder", "map_search", "Save maps and terrain heights over an area for use without"
                + " a network", () -> app.docks.setOpen(sa.app.maps.MapSetBuilder.PANE, true))
            .button("terrain", "Terrain Discovery", "landscape_fill", "See where loaded DTED covers, how fine it is, and its"
                + " heights", () -> app.docks.toggle("terraindiscovery"))
            .button("passwords", "Server Passwords", "database", "Logins for map and Data Sync servers",
                () -> sa.app.dialogs.ServerPasswordsDialog.show(this, app))
            .separator()
            .button("addfav", "Add Favorite", "star_add", "Save the active workspace's view to Favorites",
                () -> sa.app.panes.FavoritesPane.addCurrent(app, this))
            .button("managefav", "Manage Favorites", "star_settings", "Go to, edit or delete saved views",
                () -> sa.app.panes.FavoritesPane.manage(app, this));
        favoriteButtons();
        sa.app.panes.FavoritesPane.onChange(app, () -> javax.swing.SwingUtilities.invokeLater(this::favoriteButtons));

        ribbon.tab("Data");
        for (String fmt : new String[] {"CSV", "GPX", "KML", "NMEA", "RML"}) {
            boolean ready = !fmt.equals("RML");
            String tip = fmt.equals("KML") ? KML_IMPORT : fmt.equals("NMEA")
                ? "Import a recorded NMEA log as a track" : "Import a " + fmt + " file as an overlay";
            ribbon.tab("Data").button("import" + fmt, fmt, "upload_file", ready ? tip : "Import " + fmt + ". " + LATER,
                ready ? () -> sa.app.maps.FileImport.choose(this, app, fmt) : () -> { });
        }
        ribbon.tab("Data").separator();
        for (String fmt : new String[] {"CSV", "GPX", "KML", "NMEA", "RML"}) {
            boolean ready = !fmt.equals("RML");
            String tip = fmt.equals("KML") ? KML_EXPORT : fmt.equals("NMEA") ? "Save a recorded track as an NMEA log"
                : "Save everything shown on the map as a " + fmt + " file";
            ribbon.tab("Data").button("export" + fmt, fmt, "download", ready ? tip : "Export " + fmt + ". " + LATER,
                ready ? () -> sa.app.maps.FileImport.export(this, app, fmt) : () -> { });
        }

        ribbon.tab("Draw")
            .button("selector", "Selector", "arrow_selector_tool", "Stop drawing and select items",
                () -> globe().ifPresent(GlobePane::cancelInteraction))
            .separator()
            .button("arrow", "Arrow", "north_east", "Draw an arrow: click its tail, then its head", () -> draw(Drawings.Kind.ARROW, false))
            .button("polyline", "Polyline", "polyline", "Click each point; double click or Enter to finish",
                () -> draw(Drawings.Kind.POLYLINE, false))
            .button("freeline", "Polyline", "gesture", "Draw a line freehand by dragging", () -> draw(Drawings.Kind.POLYLINE, true))
            .button("square", "Square", "square", "Click one corner, then the opposite one", () -> draw(Drawings.Kind.SQUARE, false))
            .button("rectangle", "Rectangle", "rectangle", "Click one corner, then the opposite one",
                () -> draw(Drawings.Kind.RECTANGLE, false))
            .button("polygon", "Polygon", "pentagon", "Click each corner; double click or Enter to close",
                () -> draw(Drawings.Kind.POLYGON, false))
            .button("freepolygon", "Polygon", "draw", "Draw an area freehand by dragging", () -> draw(Drawings.Kind.POLYGON, true))
            .button("circle", "Circle", "circle", "Click the center, then the edge", () -> draw(Drawings.Kind.CIRCLE, false))
            .button("ellipse", "Ellipse", "ellipse_outline", "Click the center, then each radius",
                () -> draw(Drawings.Kind.ELLIPSE, false))
            .separator()
            .button("callout", "Text Callout", "chat", "Place a text callout", () -> draw(Drawings.Kind.LABEL, false))
            .button("textlabel", "Text Label", "format_shapes", "Place a text label", () -> draw(Drawings.Kind.LABEL, false))
            .button("rangefan", "RangeFan", "target", "Click the globe to place a range fan, then set it in Properties",
                this::rangeFan);

        ribbon.tab("View")
            .button("gotoarea", "Go to Area", "zoom_in_map", "Drag a box on the globe to zoom to it",
                this::goToArea)
            .button("globeview", "Globe View", "public", "Zoom out to see the whole globe",
                () -> controller().ifPresent(c -> c.flyTo(CameraState.lookingDown(c.state().latitude(),
                    c.state().longitude(), 15_000_000), 1200)))
            .button("defheading", "Default Heading", "assistant_navigation", "Turn north up", () -> controller().ifPresent(CameraController::resetHeading))
            .button("deftilt", "Default Tilt", "refresh", "Look straight down", () -> controller().ifPresent(CameraController::resetTilt))
            .button("defboth", "Default Heading and Tilt", "sync", "North up, looking straight down",
                () -> controller().ifPresent(CameraController::resetHeadingAndTilt))
            .button("keepinview", "Keep in View", "center_focus_strong", "Choose an item to keep in the middle of a globe",
                this::keepInViewDialog);

        ribbon.tab("Plugins")
            .button("plugins", "Plugins", "extension", "Install and manage plugins", () -> app.docks.toggle("plugins"));

        ribbon.tab("Range & Bearing")
            .button("dynmeasure", "Dynamic Measure", "measure_dynamic", "Measure between two clicks until you stop the tool; the line goes when it stops",
                () -> measure(true))
            .button("measure", "Measure", "measure_line", "Click two points to measure between them", () -> measure(false))
            .button("bullseye", "Bullseye", "asterisk", "Press the center and drag to the edge", () -> draw(Drawings.Kind.BULLSEYE, false))
            .button("rbcircle", "R&B Circle", "adjust", "Click the center, then the edge",
                () -> draw(Drawings.Kind.RANGE_RING, false))
            .button("drifter", "Drifter", "architecture", "Move markers on a heading or along a route at a set speed",
                () -> app.docks.toggle("drifter"))
            .button("bloodhound", "Bloodhound", "sound_detection_dog_barking", "Live range and bearing to an item as either moves",
                () -> app.docks.toggle("bloodhound"));

        ribbon.tab("Help")
            .button("about", "About", "info", "About " + Product.NAME, this::about)
            .button("glinfo", "OpenGL Info", "memory", "The renderer the globes use", () ->
                JOptionPane.showMessageDialog(this, app.engine == null ? "The globe did not start." : app.engine.rendererInfo()
                    + "\n\n" + tileTraffic(app.engine.networkStats()), "OpenGL Info", JOptionPane.INFORMATION_MESSAGE,
                    Icons.picture("opengl", 96, 48)))
            .button("keys", "Keyboard Shortcuts", "keyboard", "List the keys (F1)", () -> sa.app.dialogs.ShortcutsDialog.show(this))
            .button("help", Product.NAME + " Help", "support", "Open the " + Product.NAME + " guide", () -> openPage(HELP_URL))
            .button("report", "Report Issue", "warning", "Report a problem or ask for a feature", () -> openPage(ISSUE_URL));

        ribbon.tab("Digital Pointer")
            .button("mark", "Mark", "close", "Put a red X where you click the globe, only for you; click Mark again to lock it",
                this::mark)
            .button("dp1", "DP1", "my_location", DP_TIP, () -> pointer(1))
            .button("dp2", "DP2", "my_location", DP_TIP, () -> pointer(2))
            .button("dp3", "DP3", "my_location", DP_TIP, () -> pointer(3))
            .button("placereds", "Place Reds", "add_diamond", "Each click places a hostile point; Esc to stop", this::placeReds)
            .button("localdp", "Local DP", "captive_portal", "Type a position to point at in your own workspaces only", this::localPointer);

        for (int n = 1; n <= sa.app.comms.DigitalPointers.COUNT; n++) {
            int index = n;
            ribbon.onRightClick("dp" + n, () -> removePointer(index));
        }

        ribbon.setIcon("glinfo", Icons.picture("opengl", 34, 30));

        for (String fmt : new String[] {"CSV", "GPX", "KML", "NMEA", "RML"}) {
            for (boolean out : new boolean[] {false, true}) {
                sa.app.ui.FileTypeIcon icon = sa.app.ui.FileTypeIcon.of(fmt, 30, out);
                ribbon.setIcon((out ? "export" : "import") + fmt, icon, icon.disabled());
            }
        }
        ribbon.select("Home");
        for (String id : List.of("importRML", "exportRML")) {
            ribbon.setEnabled(id, false);
        }
        // Adds each moved item and our own position to their trails.
        app.store.addListener((item, removed) -> {
            if (item != null && !removed) {
                app.drawings.tracks.record(item.uid(), item.position(), Instant.now());
                if (item.shape().isEmpty()) {
                    app.drawings.playback.record(item.uid(), item.title(), item.position(), Instant.now());
                }
            }
        });
        app.self.addListener(() -> app.drawings.tracks.record(app.self.uid(), app.self.position(), Instant.now()));
        // Starts the playback log with what is already on the map.
        app.store.all().stream().filter(i -> i.shape().isEmpty()).forEach(i -> app.drawings.playback.record(i.uid(),
            i.title(), i.position(), i.updated() == null ? Instant.now() : i.updated()));
        // Bloodhound stops when either end leaves the map
        app.store.addListener((item, removed) -> app.drawings.bloodhound().ifPresent(b -> {
            if (removed && (app.store.get(b.toUid()).isEmpty()
                || (b.fromUid() != null && app.store.get(b.fromUid()).isEmpty()))) {
                app.drawings.setBloodhound(null);
                app.notify("Bloodhound stopped: its item was removed");
            }
        }));
        getRootPane().registerKeyboardAction(e -> GoToDialog.show(this, app),
            javax.swing.KeyStroke.getKeyStroke("control F"), javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private Optional<GlobePane> globe() {
        return Optional.ofNullable(app.activeGlobe());
    }

    private Optional<CameraController> controller() {
        return globe().map(GlobePane::controller);
    }

    // Starts a drawing tool on the focused globe.
    private void draw(Drawings.Kind kind, boolean freehand) {
        globe().ifPresent(g -> {
            String prompt = switch (kind) {
                case POLYLINE, POLYGON -> freehand ? "Drag to draw. Release to finish."
                    : "Click each point. Double click or Enter to finish. Esc to cancel.";
                case LABEL -> "Click where the text goes.";
                default -> "Press and drag on the map to draw it. Esc to cancel.";
            };
            g.armDraw(kind, freehand, prompt, pts -> {
                String title;
                if (kind == Drawings.Kind.LABEL) {
                    title = JOptionPane.showInputDialog(this, "Text:", "Text Label", JOptionPane.PLAIN_MESSAGE);
                    if (title == null || title.isBlank()) {
                        return;
                    }
                } else {
                    title = shapeName(kind, freehand);
                }
                addDrawn(kind, freehand, pts, title, SHAPE_COLOR, SHAPE_FILL).ifPresent(uid -> {
                    app.store.select(uid);
                    app.docks.setOpen("properties", true);
                });
            });
        });
    }

    // Lists items marked Keep In View and keeps the chosen one in the middle of the chosen globe.
    private void keepInViewDialog() {
        keepMarked.removeIf(uid -> app.store.get(uid).isEmpty());
        javax.swing.DefaultListModel<MapItem> model = new javax.swing.DefaultListModel<>();
        keepMarked.forEach(uid -> app.store.get(uid).ifPresent(model::addElement));
        javax.swing.JList<MapItem> list = new javax.swing.JList<>(model);
        list.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> l, Object v, int i,
                                                                   boolean sel, boolean focus) {
                return super.getListCellRendererComponent(l, v instanceof MapItem m ? m.title() : v, i, sel, focus);
            }
        });
        List<GlobePane> globes = app.workspace.globes();
        String[] names = new String[globes.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = "Workspace " + (i + 1);
        }
        javax.swing.JComboBox<String> globe = new javax.swing.JComboBox<>(names);
        globe.setSelectedIndex(Math.max(0, globes.indexOf(app.activeGlobe())));
        JPanel body = new JPanel(new java.awt.BorderLayout(0, 6));
        body.add(sa.app.ui.PaneKit.stretch(new javax.swing.JLabel("Globe"), new javax.swing.JComponent[] {globe}),
            java.awt.BorderLayout.NORTH);
        if (model.isEmpty()) {
            body.add(new javax.swing.JLabel("No items yet. Choose Keep In View from an item's menu to add it."),
                java.awt.BorderLayout.CENTER);
        } else {
            javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(list);
            scroll.setPreferredSize(new java.awt.Dimension(280, 180));
            body.add(scroll, java.awt.BorderLayout.CENTER);
            list.setSelectedIndex(0);
        }
        Object[] options = {"Keep in View", "Stop", "Close"};
        int choice = JOptionPane.showOptionDialog(this, body, "Keep in View", JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE, null, options, options[model.isEmpty() ? 1 : 0]);
        GlobePane g = globes.isEmpty() ? null : globes.get(Math.max(0, globe.getSelectedIndex()));
        if (g == null) {
            return;
        }
        if (choice == 0 && list.getSelectedValue() != null) {
            following.put(g, list.getSelectedValue().uid());
            app.notify("Following " + list.getSelectedValue().title() + " on " + names[globes.indexOf(g)]);
        } else if (choice == 1) {
            following.remove(g);
        }
    }

    // Zooms the focused globe to a box dragged on it.
    private void goToArea() {
        globe().ifPresent(g -> g.armDraw(Drawings.Kind.RECTANGLE, false,
            "Press and drag a box to zoom to it. Esc to cancel.", pts -> {
                if (pts.size() < 2 || g.controller() == null) {
                    return;
                }
                GeoPoint a = pts.get(0);
                GeoPoint b = pts.get(pts.size() - 1);
                GeoPoint mid = GeoPoint.of((a.latitude() + b.latitude()) / 2, (a.longitude() + b.longitude()) / 2);
                double wide = sa.core.geo.Geodesy.inverse(GeoPoint.of(mid.latitude(), a.longitude()),
                    GeoPoint.of(mid.latitude(), b.longitude())).distanceMeters();
                double tall = sa.core.geo.Geodesy.inverse(GeoPoint.of(a.latitude(), mid.longitude()),
                    GeoPoint.of(b.latitude(), mid.longitude())).distanceMeters();
                double aspect = Math.max(0.1, g.getWidth() / (double) Math.max(1, g.getHeight()));
                double half = Math.tan(Math.toRadians(g.controller().state().fovY()) / 2);
                double height = Math.max(tall, wide / aspect) / 2 / half;
                g.controller().flyTo(new CameraState(mid.latitude(), mid.longitude(), Math.max(200, height), 0, -90,
                    g.controller().state().fovY()), 1000);
            }));
    }

    // Starts Measure or Dynamic Measure on the focused globe.
    private void measure(boolean dynamic) {
        globe().ifPresent(g -> {
            if (!dynamic) {
                g.armDraw(Drawings.Kind.MEASURE, false, "Click the start, then the end. Esc to cancel.", pts ->
                    addDrawn(Drawings.Kind.MEASURE, false, pts, shapeName(Drawings.Kind.MEASURE, false), MEASURE_COLOR));
            } else if (g.isDrawArmed(dynamicMeasure)) {
                g.cancelInteraction();
            } else {
                armDynamicMeasure(g);
            }
        });
    }

    // Keeps Dynamic Measure running after each line, and takes its line away once the tool is stopped.
    private void armDynamicMeasure(GlobePane g) {
        dynamicMeasure = pts -> {
            app.drawings.clear(Drawings.Kind.MEASURE);
            app.drawings.add(Drawings.Kind.MEASURE, null, pts, MEASURE_COLOR);
            armDynamicMeasure(g);
        };
        g.armDraw(Drawings.Kind.MEASURE, false,
            "Click the start, then the end. Click Dynamic Measure again or press Esc to stop.", dynamicMeasure,
            () -> app.drawings.clear(Drawings.Kind.MEASURE));
    }

    // Adds a finished drawing as one of our items so it lists in Overlays and can be sent.
    private void addDrawn(Drawings.Kind kind, boolean freehand, List<GeoPoint> pts, String title, Color color) {
        addDrawn(kind, freehand, pts, title, color, null);
    }

    // Adds a finished drawing with its own fill color.
    private java.util.Optional<String> addDrawn(Drawings.Kind kind, boolean freehand, List<GeoPoint> pts, String title,
                                                Color color, Color fill) {
        java.util.Optional<sa.core.cot.CotEvent> e = DrawnShapes.toCot(java.util.UUID.randomUUID().toString(), kind,
            freehand, pts, title, color, fill, app.comms.identity(), Instant.now());
        e.ifPresent(ev -> app.store.put(MapItem.from(ev, MapItem.Origin.MINE)));
        return e.map(sa.core.cot.CotEvent::uid);
    }

    // Default shape name, numbered per tool.
    private String shapeName(Drawings.Kind kind, boolean freehand) {
        String base = switch (kind) {
            case CIRCLE -> "Circle";
            case RECTANGLE -> "Rectangle";
            case SQUARE -> "Square";
            case ELLIPSE -> "Ellipse";
            case RANGE_RING -> "R&B Circle";
            case BULLSEYE -> "Bullseye";
            case ARROW -> "Arrow";
            case MEASURE -> "R&B Arrow";
            case POLYGON -> "Polygon";
            default -> "Polyline";
        };
        return base + " " + shapeCounts.merge(base, 1, Integer::sum);
    }

    // Runs a radial menu action on an item.
    private void radial(String action, MapItem item, GlobePane g) {
        switch (action) {
            case "send" -> {
                if (sa.core.cot.RangeFans.isFan(item.lastEvent())) {
                    app.notify("Range fans stay on your own map; other TAK clients cannot show them");
                } else if (item.lastEvent() != null) {
                    app.comms.publish(item.lastEvent());
                    app.notify("Sent " + item.title());
                }
            }
            case "keepinview", "centeron" -> {
                if (action.equals("keepinview")) {
                    keepMarked.add(item.uid());
                }
                following.put(g, item.uid());
                app.notify("Following " + item.title() + " on " + (app.workspace.globes().indexOf(g) == 0
                    ? "Workspace 1" : "Workspace 2"));
            }
            case "goto" -> g.controller().flyTo(new CameraState(item.position().latitude(), item.position().longitude(),
                Math.min(g.controller().state().height(), 64_000), 0, -90, g.controller().state().fovY()), 1000);
            case "open" -> {
                app.store.select(item.uid());
                app.docks.setOpen("properties", true);
            }
            case "measureto" -> g.armPick("Click a point to measure to from " + item.title(),
                p -> app.drawings.add(Drawings.Kind.MEASURE, null, List.of(item.position(), p), MEASURE_COLOR));
            case "hide" -> {
                app.store.setHidden(item.uid(), true);
                app.notify(item.title() + " hidden. Show it again from Overlays.");
            }
            case "delete" -> {
                if (!sa.app.dialogs.Confirm.delete(this, item)) {
                    return;
                }
                app.store.remove(item.uid());
                if (item.origin() == MapItem.Origin.MINE) {
                    app.comms.publish(CotBuilders.delete(item.uid(), Instant.now()));
                }
            }
            case "drop-hostile", "drop-friend", "drop-neutral", "drop-unknown" -> {
                GeoPoint at = g.radialPoint();
                if (at != null) {
                    sa.app.panes.PointDropperPane.drop(app,
                        sa.core.cot.Affiliation.valueOf(action.substring(5).toUpperCase(java.util.Locale.ROOT)), "", at);
                }
            }
            case "copylocation" -> {
                GeoPoint at = g.radialPoint();
                if (at != null) {
                    String text = CoordFormat.valueOf(app.settings.get(Settings.COORD_FORMAT, "MGRS")).format(at);
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new java.awt.datatransfer.StringSelection(text), null);
                    app.notify("Copied " + text);
                }
            }
            case "move" -> {
                GeoPoint to = g.radialPoint();
                if (to != null && item != null && item.lastEvent() != null) {
                    app.store.put(item.movedTo(to, Instant.now()));
                }
            }
            case "undo" -> {
                if (!app.store.undo(item.uid(), Instant.now())) {
                    app.notify("Nothing to undo for " + item.title());
                }
            }
            case "devicelog" -> sa.app.dialogs.ItemDialogs.deviceLog(this, app, item);
            case "configure" -> {
                if (sa.core.cot.RangeFans.isFan(item.lastEvent())) {
                    app.store.select(item.uid());
                    app.docks.setOpen("properties", true);
                } else {
                    MapItem changed = sa.app.dialogs.ItemDialogs.configure(this, item, Instant.now());
                    if (changed != null) {
                        app.store.put(changed);
                    }
                }
            }
            case "fineadjust" -> fineAdjust(item, g);
            case "drifter" -> sa.app.panes.DrifterPane.setUp(app, this, item, null);
            case "breadcrumbs" -> {
                if (app.drawings.tracks.isRecording(item.uid())) {
                    app.drawings.tracks.stop(item.uid());
                    app.notify("Stopped the track for " + item.title());
                } else {
                    app.drawings.tracks.start(item.uid(), item.title());
                    app.drawings.tracks.record(item.uid(), item.position(), Instant.now());
                    app.notify("Recording a track for " + item.title());
                }
            }
            case "editable" -> sa.app.globe.ShapeEditing.edit(app, item, g, false);
            case "orientable" -> sa.app.globe.ShapeEditing.edit(app, item, g, true);
            case "clearalarms" -> {
                int n = app.clearNotes(item.uid());
                app.notify(n == 0 ? "No alarms for " + item.title() : "Cleared " + n + " alarm"
                    + (n == 1 ? "" : "s") + " for " + item.title());
            }
            case "deactivate" -> app.notify(app.toggleQuiet(item.uid())
                ? item.title() + " deactivated: its alarms and messages are off until you deactivate it again"
                : item.title() + " active again: its alarms and messages are back on");
            default -> app.notify(action + ": " + LATER);
        }
    }

    // Zooms in close on an item so one click can place it exactly, then goes back to the earlier view.
    private void fineAdjust(MapItem item, GlobePane g) {
        if (item.shape().isPresent() || item.position() == null) {
            app.notify("Fine Adjust moves points; use the shape's own tools to change " + item.title());
            return;
        }
        CameraState before = g.controller().state();
        Runnable back = () -> g.controller().flyTo(before, 600);
        g.controller().flyTo(new CameraState(item.position().latitude(), item.position().longitude(), 250, 0, -90,
            before.fovY()), 600);
        g.armPick("Fine Adjust " + item.title() + ": click its exact spot. Esc to cancel.", p -> {
            app.store.get(item.uid()).ifPresent(now -> app.store.put(now.movedTo(p, Instant.now())));
            back.run();
        }, back);
    }

    // Recenters each following globe on its item.
    private void followTick() {
        following.entrySet().removeIf(e -> !app.workspace.globes().contains(e.getKey()));
        following.forEach((g, uid) -> app.store.get(uid).ifPresent(i -> {
            CameraState s = g.controller().state();
            if (Math.abs(s.latitude() - i.position().latitude()) > 1e-7
                || Math.abs(s.longitude() - i.position().longitude()) > 1e-7) {
                g.controller().set(s.withPosition(i.position().latitude(), i.position().longitude()));
            }
        }));
    }

    // Toggles the navigation lock on the focused globe.
    private void toggleNavLock() {
        controller().ifPresent(c -> {
            c.setLocked(!c.isLocked());
            ribbon.setLit("navlock", c.isLocked());
            following.remove(app.activeGlobe());
        });
    }

    private JPopupMenu navLockMenu() {
        JPopupMenu m = new JPopupMenu();
        boolean locked = controller().map(CameraController::isLocked).orElse(false);
        JCheckBoxMenuItem center = new JCheckBoxMenuItem("Center view on click");
        center.setEnabled(false);
        center.setToolTipText(LATER);
        JCheckBoxMenuItem mouse = new JCheckBoxMenuItem("Allow mouse navigation", !locked);
        mouse.addActionListener(e -> toggleNavLock());
        JCheckBoxMenuItem keys = new JCheckBoxMenuItem("Allow keyboard navigation", !locked);
        keys.addActionListener(e -> toggleNavLock());
        JCheckBoxMenuItem all = new JCheckBoxMenuItem("Lock all navigation", locked);
        all.addActionListener(e -> toggleNavLock());
        m.add(center);
        m.add(mouse);
        m.add(keys);
        m.add(all);
        return m;
    }

    private int favoriteCount;

    // Puts one button per saved favorite at the end of the Maps tab.
    private void favoriteButtons() {
        for (int i = 0; i < favoriteCount; i++) {
            ribbon.tab("Maps").remove("fav" + i);
        }
        List<sa.app.panes.FavoritesPane.View> views = sa.app.panes.FavoritesPane.views(app);
        for (int i = 0; i < views.size(); i++) {
            sa.app.panes.FavoritesPane.View v = views.get(i);
            ribbon.tab("Maps").button("fav" + i, v.name(), "star", "Go to " + v.name(),
                () -> sa.app.panes.FavoritesPane.goTo(app, v));
        }
        favoriteCount = views.size();
        ribbon.revalidate();
    }

    private JPopupMenu mapsMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem layers = new JMenuItem("Maps & Layers", Icons.get("map", 16));
        layers.addActionListener(e -> app.docks.setOpen("maps", true));
        JMenuItem favs = new JMenuItem("Favorites", Icons.get("stars", 16));
        favs.addActionListener(e -> app.docks.setOpen("favorites", true));
        m.add(layers);
        m.add(favs);
        return m;
    }

    // KML/KMZ Import choices.
    private JPopupMenu kmlMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem overlay = new JMenuItem("Import KML/KMZ Overlay", Icons.get("layers", 16));
        overlay.addActionListener(e -> sa.app.maps.FileImport.choose(this, app));
        m.add(overlay);
        JMenuItem objects = new JMenuItem("Import KML/KMZ Map Objects", Icons.get("add_location", 16));
        objects.addActionListener(e -> sa.app.maps.FileImport.chooseAsObjects(this, app));
        m.add(objects);
        return m;
    }

    private JPopupMenu selectMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem rect = new JMenuItem("Rectangle", Icons.get("rectangle", 16));
        rect.addActionListener(e -> selectArea(Drawings.Kind.RECTANGLE, false));
        m.add(rect);
        JMenuItem poly = new JMenuItem("Polygon", Icons.get("pentagon", 16));
        poly.addActionListener(e -> selectArea(Drawings.Kind.POLYGON, false));
        m.add(poly);
        JMenuItem lasso = new JMenuItem("Lasso", Icons.get("gesture", 16));
        lasso.addActionListener(e -> selectArea(Drawings.Kind.POLYLINE, true));
        m.add(lasso);
        return m;
    }

    // Opens the MultiSelector and selects every item inside an outline drawn on the focused globe.
    private void selectArea(Drawings.Kind kind, boolean freehand) {
        app.docks.setOpen("multiselector", true);
        String prompt = kind == Drawings.Kind.RECTANGLE ? "Drag a box around the items to select. Esc to cancel."
            : freehand ? "Drag around the items to select. Release to finish."
            : "Click around the items to select. Double click or Enter to finish. Esc to cancel.";
        globe().ifPresent(g -> g.armDraw(kind, freehand, prompt, pts -> {
            List<GeoPoint> outline = pts;
            if (kind == Drawings.Kind.RECTANGLE && pts.size() >= 2) {
                GeoPoint a = pts.get(0);
                GeoPoint b = pts.get(pts.size() - 1);
                outline = List.of(a, GeoPoint.of(a.latitude(), b.longitude()), b, GeoPoint.of(b.latitude(), a.longitude()));
            }
            if (outline.size() < 3) {
                return;
            }
            List<MapItem> visible = app.store.all().stream().filter(i -> !app.store.isHidden(i.uid())).toList();
            app.multi.selectInside(outline, visible);
            int n = app.multi.uids().size();
            app.notify(n == 0 ? "No items inside" : "Selected " + n + (n == 1 ? " item" : " items"));
        }));
    }

    // Places a range fan sized to the view where the globe is clicked and opens its properties.
    private void rangeFan() {
        globe().ifPresent(g -> g.armPick("Click the globe to place a range fan", p -> {
            long n = app.store.all().stream().filter(i -> sa.core.cot.RangeFans.isFan(i.lastEvent())).count() + 1;
            double eye = g.controller() == null ? 0 : g.controller().state().height();
            CotEvent e = sa.core.cot.RangeFans.event(java.util.UUID.randomUUID().toString(), "Range Fan " + n, p,
                sa.core.cot.RangeFans.Fan.forView(eye), Color.WHITE.getRGB(), app.comms.identity(), Instant.now());
            app.store.put(MapItem.from(e, MapItem.Origin.MINE));
            app.store.select(e.uid());
            app.docks.setOpen("properties", true);
        }));
    }

    // Moves a local red X that is not shared to each click until Mark is clicked again.
    private void mark() {
        follow("mark", "Click the globe to place the mark. Click Mark again or press Esc to lock it.", p -> {
            app.store.remove("local-mark");
            app.store.put(localItem("local-mark", "Mark", "b-m-p-s-m", p));
        });
    }

    // Moves a shared digital pointer to each click until its button is clicked again.
    private void pointer(int n) {
        follow("dp" + n, "Click the globe to place DP" + n + ". Click DP" + n
            + " again or press Esc to lock it. Right click DP" + n + " to remove it.", p -> app.pointers.place(n, p));
    }

    // Takes a digital pointer off every map, and stops placing it.
    private void removePointer(int n) {
        globe().ifPresent(g -> {
            if (g.isArmed(follows.get("dp" + n))) {
                g.cancelInteraction();
            }
        });
        if (app.pointers.isPlaced(n)) {
            app.pointers.remove(n);
            app.notify("DP" + n + " removed");
        }
    }

    // Passes each click on the active globe to a tool until the same tool's button is clicked again.
    private void follow(String tool, String prompt, java.util.function.Consumer<GeoPoint> place) {
        globe().ifPresent(g -> {
            if (g.isArmed(follows.get(tool))) {
                g.cancelInteraction();
                return;
            }
            var handler = new java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<GeoPoint>>();
            handler.set(p -> {
                place.accept(p);
                g.armPick(prompt, handler.get());
            });
            follows.put(tool, handler.get());
            g.armPick(prompt, handler.get());
        });
    }

    // Drops and shares a hostile point on each click until Esc.
    private void placeReds() {
        globe().ifPresent(this::armRed);
    }

    // Re-arms the click after each drop.
    private void armRed(GlobePane g) {
        g.armPick("Click the globe to place red markers. Esc to stop.", p -> {
            PointDropperPane.drop(app, Affiliation.HOSTILE, "", p);
            armRed(g);
        });
    }

    // Places a local pointer at a typed position.
    private void localPointer() {
        String text = JOptionPane.showInputDialog(this, "Location (MGRS, Deg, DM, DMS or UTM):", "Place Local DP",
            JOptionPane.PLAIN_MESSAGE);
        if (text == null || text.isBlank()) {
            return;
        }
        try {
            GeoPoint p = CoordParser.parse(text);
            app.store.remove("local-dp");
            app.store.put(localItem("local-dp", "Digital Pointer", "b-m-p-s-p-i", p));
            controller().ifPresent(c -> c.lookAt(p, Math.min(c.state().height(), 20_000)));
        } catch (IllegalArgumentException e) {
            sa.app.AppContext.SYSTEM.error("Place Local DP", "Cannot read that position.");
        }
    }

    private static MapItem localItem(String uid, String title, String type, GeoPoint p) {
        Instant now = Instant.now();
        XmlElement detail = new XmlElement("detail", Map.of(), List.of(XmlElement.of("contact", Map.of("callsign", title))), "");
        CotEvent e = new CotEvent(uid, type, "h-e", now, now, now.plusSeconds(86_400), p.latitude(), p.longitude(),
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
        return MapItem.from(e, MapItem.Origin.MINE);
    }

    // Builds the application menu.
    private JPopupMenu appMenu() {
        JPopupMenu m = new JPopupMenu();
        // Project actions for New, Open, Save and Save As.
        Runnable[] project = {() -> app.projects.newProject(this), () -> app.projects.open(this), app.projects::save,
            () -> app.projects.saveAs(this)};
        String[][] projectItems = {{"New", "add"}, {"Open", "folder_open"}, {"Save", "download"}, {"Save As", "download"}};
        for (int i = 0; i < projectItems.length; i++) {
            JMenuItem item = new JMenuItem(projectItems[i][0], Icons.get(projectItems[i][1], 16));
            Runnable action = project[i];
            item.addActionListener(e -> action.run());
            m.add(item);
        }
        JMenuItem pack = new JMenuItem("Package", Icons.get("inventory_2", 16));
        pack.setToolTipText("Save your items as a TAK data package for ATAK, WinTAK or TAKX");
        pack.addActionListener(e -> sa.app.dialogs.ProjectDialogs.exportPackage(this, app));
        m.add(pack);
        JMenuItem cleaner = new JMenuItem("Project Cleaner", Icons.get("cleaning_services", 16));
        cleaner.setToolTipText("Archive or delete older projects");
        cleaner.addActionListener(e -> sa.app.dialogs.ProjectDialogs.cleaner(this, app));
        m.add(cleaner);
        JMenuItem clear = new JMenuItem("Clear Content", Icons.get("delete", 16));
        clear.addActionListener(e -> clearContent());
        m.add(clear);
        m.addSeparator();
        JMenu shot = new JMenu("Screen Shot");
        JMenuItem appShot = new JMenuItem("Screen Shot Entire Application");
        appShot.addActionListener(e -> saveShot(paintOf(getRootPane()), "png"));
        shot.add(appShot);
        JMenuItem globeShot = new JMenuItem("Screen Shot Globe");
        globeShot.addActionListener(e -> {
            if (app.activeGlobe() != null) {
                saveShot(paintOf(app.activeGlobe()), "png");
            }
        });
        shot.add(globeShot);
        JMenuItem tiffShot = new JMenuItem("Screen Shot as GeoTIFF");
        tiffShot.addActionListener(e -> geoTiffShot());
        shot.add(tiffShot);
        m.add(shot);
        m.addSeparator();
        JMenuItem projectSettings = new JMenuItem("Project Settings", Icons.get("settings", 16));
        projectSettings.addActionListener(e -> sa.app.dialogs.ProjectDialogs.settings(this, app));
        m.add(projectSettings);
        JMenuItem pluginPrefs = new JMenuItem("Plugin Preferences", Icons.get("extension", 16));
        pluginPrefs.addActionListener(e -> sa.app.dialogs.ProjectDialogs.pluginPreferences(this, app));
        m.add(pluginPrefs);
        JMenuItem settings = new JMenuItem("Settings", Icons.get("settings", 16));
        settings.addActionListener(e -> app.docks.setOpen("settings", true));
        m.add(settings);
        JMenuItem quit = new JMenuItem("Quit", Icons.get("close", 16));
        quit.addActionListener(e -> {
            if (sa.app.dialogs.Confirm.quit(this)) {
                quit();
            }
        });
        m.add(quit);
        return m;
    }

    // Removes received items and drawings but keeps our own markers.
    private void clearContent() {
        javax.swing.JToggleButton lock1 = new javax.swing.JToggleButton(Icons.get("lock_open", 16));
        javax.swing.JToggleButton lock2 = new javax.swing.JToggleButton(Icons.get("lock_open", 16));
        javax.swing.JCheckBox maps = new javax.swing.JCheckBox("Clear maps & imagery");
        javax.swing.JButton clear = new javax.swing.JButton("Clear Content", Icons.get("delete", 16));
        clear.setEnabled(false);
        Runnable check = () -> {
            for (javax.swing.JToggleButton b : new javax.swing.JToggleButton[] {lock1, lock2}) {
                b.setIcon(Icons.get(b.isSelected() ? "lock" : "lock_open", 16));
                b.setToolTipText(b.isSelected() ? "Locked" : "Lock");
            }
            clear.setEnabled(lock1.isSelected() && lock2.isSelected());
        };
        lock1.addActionListener(e -> check.run());
        lock2.addActionListener(e -> check.run());
        check.run();
        for (javax.swing.JToggleButton b : new javax.swing.JToggleButton[] {lock1, lock2}) {
            b.setPreferredSize(new java.awt.Dimension(52, clear.getPreferredSize().height));
        }
        javax.swing.JLabel warning = new javax.swing.JLabel("Warning: All data will be permanently erased",
            javax.swing.JLabel.CENTER);
        warning.setForeground(Theme.palette().alert());
        warning.setAlignmentX(0.5f);
        javax.swing.JLabel lockHint = new javax.swing.JLabel("Lock both buttons to enable", javax.swing.JLabel.CENTER);
        lockHint.setAlignmentX(0.5f);
        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.CENTER, 8, 0));
        buttons.setOpaque(false);
        buttons.add(lock1);
        buttons.add(lock2);
        buttons.add(clear);
        buttons.setAlignmentX(0.5f);
        maps.setAlignmentX(0f);
        JPanel body = new JPanel();
        body.setLayout(new javax.swing.BoxLayout(body, javax.swing.BoxLayout.Y_AXIS));
        body.setBorder(javax.swing.BorderFactory.createEmptyBorder(12, 14, 12, 14));
        body.add(warning);
        body.add(javax.swing.Box.createVerticalStrut(12));
        javax.swing.JLabel text = sa.app.ui.PaneKit.hint("Clearing content permanently deletes everything on the map"
            + " in this project, including your own markers, drawings, routes and imported files. Contacts stay."
            + " This operation cannot be undone.", 420);
        text.setForeground(Theme.palette().text());
        JPanel textRow = new JPanel(new BorderLayout());
        textRow.setOpaque(false);
        textRow.add(text);
        textRow.setAlignmentX(0.5f);
        body.add(textRow);
        body.add(javax.swing.Box.createVerticalStrut(10));
        JPanel mapsRow = new JPanel(new BorderLayout());
        mapsRow.setOpaque(false);
        mapsRow.add(maps, BorderLayout.WEST);
        mapsRow.setAlignmentX(0.5f);
        body.add(mapsRow);
        body.add(javax.swing.Box.createVerticalStrut(12));
        body.add(lockHint);
        body.add(javax.swing.Box.createVerticalStrut(6));
        body.add(buttons);
        javax.swing.JDialog d = new javax.swing.JDialog(this, "Clear Content?", true);
        d.setContentPane(body);
        boolean[] go = {false};
        clear.addActionListener(e -> {
            go[0] = true;
            d.dispose();
        });
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), javax.swing.KeyStroke.getKeyStroke("ESCAPE"),
            javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.pack();
        d.setLocationRelativeTo(this);
        d.setVisible(true);
        if (!go[0]) {
            return;
        }
        following.clear();
        app.projects.clearMap();
        app.projects.saveNow();
        if (maps.isSelected()) {
            Product.clearCacheOnNextStart();
            app.notify("Map content cleared. Downloaded maps are deleted the next time " + Product.NAME + " starts.");
        } else {
            app.notify("Map content cleared");
        }
    }

    // Paints a component into an image.
    private static BufferedImage paintOf(java.awt.Component c) {
        BufferedImage img = new BufferedImage(Math.max(1, c.getWidth()), Math.max(1, c.getHeight()),
            BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = img.createGraphics();
        c.paint(g);
        g.dispose();
        return img;
    }

    // Saves the focused globe as a north-up GeoTIFF of the area it shows.
    private void geoTiffShot() {
        GlobePane g = app.activeGlobe();
        GlobePane.MapShot shot = g == null ? null : g.mapShot().orElse(null);
        if (shot == null) {
            return;
        }
        java.util.Optional<sa.app.globe.GeoTiff.Bounds> b = sa.app.globe.GeoTiff.visible(shot.camera());
        if (b.isEmpty()) {
            app.notify("Screen shot failed: the globe is not in view");
            return;
        }
        BufferedImage img = sa.app.globe.GeoTiff.resample(shot.image(), shot.camera(), b.get(), g.getWidth(),
            g.getHeight());
        Path file = shotFile("tif");
        try {
            Files.createDirectories(file.getParent());
            sa.app.globe.GeoTiff.write(img, b.get(), file);
            app.notify("Screen shot saved to " + file);
        } catch (java.io.IOException e) {
            app.notify("Screen shot failed: " + e.getMessage());
        }
    }

    // Saves an image in Pictures.
    private void saveShot(BufferedImage img, String ext) {
        Path file = shotFile(ext);
        try {
            Files.createDirectories(file.getParent());
            ImageIO.write(img, ext, file.toFile());
            app.notify("Screen shot saved to " + file);
        } catch (java.io.IOException e) {
            app.notify("Screen shot failed: " + e.getMessage());
        }
    }

    // Time-stamped file in Pictures for a screen shot.
    private static Path shotFile(String ext) {
        String name = Product.NAME.replace(' ', '_') + "_" + DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss",
            Locale.ROOT).withZone(ZoneOffset.UTC).format(Instant.now()) + "." + ext;
        return Path.of(System.getProperty("user.home"), "Pictures").resolve(name);
    }

    // Keys that move between the map, the ribbon and the panels.
    private boolean moveFocus(java.awt.event.KeyEvent e) {
        int code = e.getKeyCode();
        boolean ctrl = e.getModifiersEx() == java.awt.event.InputEvent.CTRL_DOWN_MASK;
        if (code == java.awt.event.KeyEvent.VK_F1 && e.getModifiersEx() == 0) {
            sa.app.dialogs.ShortcutsDialog.show(this);
        } else if (code == java.awt.event.KeyEvent.VK_F6) {
            nextRegion(e.isShiftDown() ? -1 : 1);
        } else if (code == java.awt.event.KeyEvent.VK_F10 && e.getModifiersEx() == 0) {
            ribbon.focusSelectedTab();
        } else if (ctrl && code >= java.awt.event.KeyEvent.VK_1 && code <= java.awt.event.KeyEvent.VK_9) {
            ribbon.focusTab(code - java.awt.event.KeyEvent.VK_1);
        } else if (code == java.awt.event.KeyEvent.VK_ESCAPE && getFocusOwner() != null
            && javax.swing.SwingUtilities.isDescendingFrom(getFocusOwner(), ribbon)) {
            app.workspace.active().requestFocusInWindow();
        } else {
            return false;
        }
        return true;
    }

    private void nextRegion(int by) {
        java.util.List<java.awt.Container> regions = java.util.List.of(app.workspace.active(), ribbon,
            app.docks.side(Pane.Side.LEFT), app.docks.side(Pane.Side.RIGHT), app.docks.side(Pane.Side.BOTTOM), status);
        java.awt.Component now = getFocusOwner();
        int at = 0;
        for (int i = 0; i < regions.size(); i++) {
            if (now != null && javax.swing.SwingUtilities.isDescendingFrom(now, regions.get(i))) {
                at = i;
            }
        }
        for (int i = 1; i <= regions.size(); i++) {
            java.awt.Container next = regions.get(Math.floorMod(at + by * i, regions.size()));
            if (next == app.workspace.active() ? next.requestFocusInWindow() : sa.app.ui.Keys.focusFirst(next)) {
                return;
            }
        }
    }

    private void about() {
        JOptionPane.showMessageDialog(this, Product.NAME + " " + Product.VERSION + "\n" + Product.ORGANIZATION
            + "\n\nGlobe: Cesium Native 0.66 with an OpenGL 4.1 renderer\n"
            + "Offline backdrop: NASA Blue Marble\n"
            + (app.engine == null ? "" : app.engine.rendererInfo()), "About " + Product.NAME,
            JOptionPane.INFORMATION_MESSAGE);
    }

    // Formats this session's tile request counts.
    private static String tileTraffic(long[] s) {
        return String.format(java.util.Locale.ROOT, "Map tiles this session: %,d requests, %,d from the network (%.1f MB),"
            + " %,d from the disk cache", s[0], s[1], s[2] / 1048576.0, Math.max(0, s[0] - s[1]));
    }

    // Updates the TAK Network Status light.
    private void updateNetwork() {
        var servers = app.comms.servers().values();
        status.setNetwork(servers.isEmpty() ? StatusBar.Network.NONE
            : servers.stream().anyMatch(c -> c.state() == TakServerConnection.State.CONNECTED)
            ? StatusBar.Network.UP : StatusBar.Network.DOWN);
        if (app.comms.mesh().state() == MeshTransport.State.FAILED) {
            app.notify("Mesh could not start: " + app.comms.mesh().failure());
        }
    }

    // Toggles fullscreen for the workspaces.
    private void toggleFullscreen() {
        fullscreen = !fullscreen;
        for (java.awt.Component c : new java.awt.Component[] {ribbon, status, app.docks.side(Pane.Side.LEFT),
            app.docks.side(Pane.Side.RIGHT), app.docks.side(Pane.Side.BOTTOM)}) {
            c.setVisible(!fullscreen);
        }
        java.awt.GraphicsDevice screen = getGraphicsConfiguration().getDevice();
        if (screen.isFullScreenSupported()) {
            screen.setFullScreenWindow(fullscreen ? this : null);
        } else if (fullscreen) {
            setExtendedState(getExtendedState() | MAXIMIZED_BOTH);
        }
        app.workspace.globes().forEach(g -> g.setFullscreen(fullscreen));
        getContentPane().revalidate();
        repaint();
    }

    // Opens a web page, or copies its address when no browser opens.
    private void openPage(String url) {
        Thread.startVirtualThread(() -> {
            try {
                sa.app.ui.Browser.open(url);
            } catch (java.io.IOException | RuntimeException e) {
                javax.swing.SwingUtilities.invokeLater(() -> {
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new java.awt.datatransfer.StringSelection(url), null);
                    app.notify("No browser opened; copied " + url);
                });
            }
        });
    }

    public void quit() {
        app.projects.saveNow();
        dispose();
        Main.shutdown(app);
    }
}
