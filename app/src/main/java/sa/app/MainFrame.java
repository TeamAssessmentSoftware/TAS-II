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
import sa.app.panes.LayoutPanes;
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

/**
 * The main window, laid out as TAKX 5.8 lays it out: the ribbon with TAKX's tabs and buttons in
 * TAKX's order, panes docked left, right and along the bottom, the globe workspace in the middle and
 * the status bar at the foot. This class also carries out what the ribbon buttons and radial menu do.
 */
public final class MainFrame extends JFrame {

    private static final String LATER = PaneKit.LATER;
    private boolean fullscreen;
    private static final String KML_IMPORT = "Import a KML or KMZ file as an overlay; you can also drop one on a globe";
    private static final String KML_EXPORT = "Save everything shown on the map as a KML or KMZ file";
    private static final Color SHAPE_COLOUR = new Color(0xFFE35E);
    private static final Color MEASURE_COLOUR = new Color(0x2F7DFF);

    private final AppContext app;
    private final Ribbon ribbon;
    private final StatusBar status;
    // globes following an item from the radial menu's Center On, keyed by globe
    private final Map<GlobePane, String> following = new HashMap<>();
    // next number for each default drawing name, so names run Rectangle 1, Rectangle 2 as in ATAK
    private final java.util.Map<String, Integer> shapeCounts = new java.util.HashMap<>();

    public MainFrame(AppContext app) {
        super(Product.NAME);
        this.app = app;
        // the title names the open project, as TAKX's does
        app.projects.onName(n -> setTitle(Product.NAME + " - " + n));
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(900, 560));
        // the TAS eagle, the one thing TAS II carries over from TAS; desktops pick the size they need
        setIconImages(List.of(16, 32, 48, 64, 128, 256).stream()
            .map(n -> new javax.swing.ImageIcon(MainFrame.class.getResource("logo/logo-" + n + ".png")).getImage())
            .toList());

        status = new StatusBar(CoordFormat.valueOf(app.settings.get(Settings.COORD_FORMAT, "MGRS")), f -> {
            app.settings.set(Settings.COORD_FORMAT, f.name());
            app.workspace.globes().forEach(g -> g.setCoordFormat(f));
        }, () -> app.docks.setOpen("notifications", true), () -> app.docks.setOpen("takserver", true));
        app.addNoteListener(() -> status.setMessageCount(app.notes().size()));
        app.comms.addTrafficListener(status::blink);
        // emergencies from other users land in System Messages, as TAKX lists them
        app.comms.addAlertListener(app::notify);

        registerPanes();
        ribbon = new Ribbon(Ribbon.appMenuButton(this::appMenu), null);
        buildRibbon();
        app.docks.addListener((id, open) -> ribbon.setLit(id, open));

        app.workspace.onGlobe(g -> g.setElevation(app.elevation));
        // over terrain the cameras keep above the ground, read from the same height tiles as Elev
        app.workspace.onGlobe(g -> {
            if (g.controller() != null) {
                g.controller().setGround((lat, lon) -> {
                    if (!app.layers.hasTerrain()) {
                        return Double.NaN;
                    }
                    return app.elevation.at(sa.core.geo.GeoPoint.of(lat, lon), 10)
                        instanceof sa.app.maps.Elevation.Reading.Metres m ? m.value() : Double.NaN;
                });
            }
        });
        app.workspace.onGlobe(g -> {
            g.setCoordFormat(status.format());
            g.setRadialHandler(this::radial);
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

        JPanel centre = new JPanel(new BorderLayout());
        centre.add(app.docks.side(Pane.Side.LEFT), BorderLayout.WEST);
        centre.add(app.workspace, BorderLayout.CENTER);
        // KML and KMZ files dropped on either globe import as file overlays, as in TAKX
        sa.app.maps.FileImport.acceptDrops(app.workspace, app);
        centre.add(app.docks.side(Pane.Side.RIGHT), BorderLayout.EAST);
        centre.add(app.docks.side(Pane.Side.BOTTOM), BorderLayout.SOUTH);

        app.workspace.onGlobe(g -> {
            g.setFullscreenHandler(this::toggleFullscreen);
            g.setFullscreen(fullscreen);
        });
        // F11 toggles fullscreen from anywhere in the window, before any field or table can take the key
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e -> {
            if (e.getID() == java.awt.event.KeyEvent.KEY_PRESSED && e.getKeyCode() == java.awt.event.KeyEvent.VK_F11
                && javax.swing.SwingUtilities.getWindowAncestor(e.getComponent()) == this) {
                toggleFullscreen();
                return true;
            }
            return false;
        });
        getRootPane().registerKeyboardAction(e -> {
            if (fullscreen) {
                toggleFullscreen();
            }
        }, javax.swing.KeyStroke.getKeyStroke("ESCAPE"), javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.palette().chrome());
        root.add(ribbon, BorderLayout.NORTH);
        root.add(centre, BorderLayout.CENTER);
        root.add(status, BorderLayout.SOUTH);
        setContentPane(root);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                quit();
            }
        });
        updateNetwork();
    }

    public Ribbon ribbon() {
        return ribbon;
    }

    // panes in TAKX's places: tool lists on the left, item and comms panes on the right, Playback below
    private void registerPanes() {
        reg("overlays", "Overlays", "layers", Pane.Side.LEFT, true, () -> OverlaysPane.create(app));
        reg("maps", "Maps", "map", Pane.Side.LEFT, true, () -> MapsPane.create(app));
        reg("multiselector", "MultiSelector Tool", "select", Pane.Side.LEFT, true, LayoutPanes::multiSelector);
        reg("citysearch", "City Search", "search", Pane.Side.LEFT, false, () -> CitySearchPane.create(app));
        reg("devices", "Devices", "mobile", Pane.Side.LEFT, false, LayoutPanes::devices);
        reg("files", "Files", "description", Pane.Side.LEFT, false, LayoutPanes::files);
        reg("sensorfeeds", "Sensor Feeds", "sensors", Pane.Side.LEFT, false, LayoutPanes::sensorFeeds);
        reg("media", "Media", "perm_media", Pane.Side.LEFT, false, LayoutPanes::media);
        reg("settings", "Settings", "settings", Pane.Side.LEFT, false, () -> SettingsPane.create(app));
        reg("takserver", "TAK Server", "dns", Pane.Side.RIGHT, false, () -> ConnectionsPane.create(app));
        reg("contacts", "Contacts", "groups", Pane.Side.RIGHT, false, () -> ContactsPane.create(app));
        reg("elevation", "Elevation Tools", "landscape_2", Pane.Side.RIGHT, false, LayoutPanes::elevationTools);
        reg("alert", "ALERT", "warning", Pane.Side.RIGHT, false, () -> AlertPane.create(app));
        reg("pointdropper", "Point Dropper", "add_location", Pane.Side.RIGHT, false, () -> PointDropperPane.create(app));
        reg("routes", "Routes", "route", Pane.Side.RIGHT, false, () -> sa.app.panes.RoutesPane.create(app));
        reg("chats", "Chats", "chat_bubble", Pane.Side.RIGHT, false, () -> ChatsPane.create(app));
        reg("properties", "Properties", "settings", Pane.Side.RIGHT, false, () -> PropertiesPane.create(app));
        reg("datapackages", "Data Packages", "inventory_2", Pane.Side.RIGHT, false, LayoutPanes::dataPackages);
        reg("datasync", "Data Sync", "sync", Pane.Side.RIGHT, false, LayoutPanes::dataSync);
        reg("2525", "2525", "military_tech", Pane.Side.RIGHT, false, LayoutPanes::tacGraphics);
        reg("tracks", "Tracks", "conversion_path", Pane.Side.RIGHT, false, () -> LayoutPanes.tracks(app));
        reg("notifications", "System Messages", "feedback", Pane.Side.RIGHT, false, () -> NotificationsPane.create(app));
        reg("playback", "Playback", "history", Pane.Side.BOTTOM, false, LayoutPanes::playback);
    }

    private void reg(String id, String title, String icon, Pane.Side side, boolean flap,
                     java.util.function.Supplier<javax.swing.JComponent> content) {
        app.docks.register(new Pane(id, title, icon, side, content), flap);
    }

    // the ribbon, tab for tab and button for button as TAKX 5.8 shows it
    private void buildRibbon() {
        ribbon.tab("Home")
            .split("navlock", "Navigation Lock", "explore_off", "Lock the globe to prevent inadvertent navigation",
                this::toggleNavLock, this::navLockMenu)
            .button("newglobe", "New Workspace", "travel_explore", "Open Workspace 2 beside Workspace 1", app.workspace::addGlobe)
            .separator()
            .toggle("overlays", "Overlays", "layers", "View a list of the items on the globe",
                on -> app.docks.setOpen("overlays", on))
            .split("maps", "Maps & Favorites", "map", "View and manage map layers and favorites",
                () -> app.docks.toggle("maps"), this::mapsMenu)
            .toggle("elevation", "Elevation Tools", "landscape_2", "Elevation Tools", on -> app.docks.setOpen("elevation", on))
            .split("select", "Select", "select", "Select a group of map features to operate on",
                () -> app.docks.setOpen("multiselector", true), this::selectMenu)
            .separator()
            .toggle("alert", "ALERT", "warning", "Broadcast an emergency alert", on -> app.docks.setOpen("alert", on))
            .separator()
            .toggle("pointdropper", "Point Dropper", "add_location", "Add points by clicking or by typing a position",
                on -> app.docks.setOpen("pointdropper", on))
            .button("drawtools", "Drawing Tools", "draw", "Select the Draw tab", () -> ribbon.select("Draw"))
            .toggle("routes", "Routes", "route", "View and create routes", on -> app.docks.setOpen("routes", on))
            .button("goto", "Go to Location", "public", "Enter coordinates and go to a location (Ctrl+F)",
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
            .toggle("files", "Files", "description", "Files attached to this project", on -> app.docks.setOpen("files", on))
            .toggle("properties", "Properties", "settings", "View and edit the selected item",
                on -> app.docks.setOpen("properties", on))
            .separator()
            .toggle("sensorfeeds", "Sensor Feeds", "sensors", "Video and sensor feeds", on -> app.docks.setOpen("sensorfeeds", on))
            .toggle("media", "Media", "perm_media", "Audio, video and image data", on -> app.docks.setOpen("media", on))
            .toggle("takserver", "TAK Server", "dns", "View and manage your TAK Server connections",
                on -> app.docks.setOpen("takserver", on))
            .toggle("datapackages", "Data Packages", "inventory_2", "View and manage your Data Packages",
                on -> app.docks.setOpen("datapackages", on))
            .toggle("datasync", "Data Sync", "sync", "View and subscribe to Data Feeds", on -> app.docks.setOpen("datasync", on))
            .toggle("2525", "2525", "military_tech", "View 2525 symbols and add them to the globe",
                on -> app.docks.setOpen("2525", on))
            .toggle("tracks", "Tracks", "conversion_path", "Breadcrumb tracks", on -> app.docks.setOpen("tracks", on));

        ribbon.tab("Maps")
            .split("maps2", "Maps & Favorites", "map", "View and manage map layers and favorites",
                () -> app.docks.toggle("maps"), this::mapsMenu)
            .separator()
            .button("connectimagery", "Connect to Imagery Server", "cloud_download", "Add an XYZ, WMS, WMTS, TMS or 3D Tiles server",
                () -> AddLayerDialog.show(this, app))
            .button("imageryfiles", "Load Imagery Files", "image", LATER, () -> { })
            .button("modelfiles", "Load Model Files", "folder_open", LATER, () -> { })
            .separator()
            .button("elevationfiles", "Load Elevation Files", "landscape_2", LATER, () -> { })
            .separator()
            .button("image", "Image", "image", LATER, () -> { })
            .button("kmlimport", "KML/KMZ Import", "upload_file", KML_IMPORT, () -> sa.app.maps.FileImport.choose(this, app))
            .button("kmlexport", "KML/KMZ Export", "open_in_new", KML_EXPORT, () -> sa.app.maps.FileImport.export(this, app))
            .button("shp", "SHP", "description", LATER, () -> { })
            .button("mapset", "Map Set Builder", "grid_on", LATER, () -> { })
            .button("terrain", "Terrain Discovery", "landscape_2", LATER, () -> { })
            .button("passwords", "Server Passwords", "key", "Keys for Google, Bing and Cesium ion",
                () -> app.docks.setOpen("settings", true))
            .separator()
            .button("addfav", "Add Favorite", "star", LATER, () -> { })
            .button("managefav", "Manage Favorites", "stars", LATER, () -> { });

        ribbon.tab("Data");
        for (String fmt : new String[] {"CSV", "GPX", "KML", "NMEA", "RML"}) {
            boolean kml = fmt.equals("KML");
            ribbon.tab("Data").button("import" + fmt, fmt, "upload_file", kml ? KML_IMPORT : "Import " + fmt + ". " + LATER,
                kml ? () -> sa.app.maps.FileImport.choose(this, app) : () -> { });
        }
        ribbon.tab("Data").separator();
        for (String fmt : new String[] {"CSV", "GPX", "KML", "NMEA", "RML"}) {
            boolean kml = fmt.equals("KML");
            ribbon.tab("Data").button("export" + fmt, fmt, "download", kml ? KML_EXPORT : "Export " + fmt + ". " + LATER,
                kml ? () -> sa.app.maps.FileImport.export(this, app) : () -> { });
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
            .button("circle", "Circle", "circle", "Click the centre, then the edge", () -> draw(Drawings.Kind.CIRCLE, false))
            .button("ellipse", "Ellipse", "radio_button_unchecked", "Click the centre, then each radius",
                () -> draw(Drawings.Kind.ELLIPSE, false))
            .separator()
            .button("callout", "Text Callout", "chat", "Place a text callout", () -> draw(Drawings.Kind.LABEL, false))
            .button("textlabel", "Text Label", "title", "Place a text label", () -> draw(Drawings.Kind.LABEL, false))
            .button("rangefan", "RangeFan", "radar", LATER, () -> { });

        ribbon.tab("View")
            .button("gotoarea", "Go to Area", "location_searching", "Click the globe to centre it there",
                () -> globe().ifPresent(g -> g.armPick("Click the globe to go there",
                    p -> g.controller().lookAt(p, g.controller().state().height()))))
            .button("globeview", "Globe View", "public", "Zoom out to see the whole globe",
                () -> controller().ifPresent(c -> c.flyTo(CameraState.lookingDown(c.state().latitude(),
                    c.state().longitude(), 15_000_000), 1200)))
            .button("defheading", "Default Heading", "explore", "Turn north up", () -> controller().ifPresent(CameraController::resetHeading))
            .button("deftilt", "Default Tilt", "refresh", "Look straight down", () -> controller().ifPresent(CameraController::resetTilt))
            .button("defboth", "Default Heading and Tilt", "sync", "North up, looking straight down",
                () -> controller().ifPresent(CameraController::resetHeadingAndTilt))
            .button("keepinview", "Keep in View", "center_focus_strong", "Keep the selected item in the middle of the globe",
                () -> app.store.selected().ifPresent(i -> globe().ifPresent(g -> following.put(g, i.uid()))));

        ribbon.tab("Plugins")
            .button("plugins", "Plugins", "extension", LATER, () -> { });

        ribbon.tab("Range & Bearing")
            .button("dynmeasure", "Dynamic Measure", "straighten", "Measure as you move: click the start, then the end",
                () -> measure(true))
            .button("measure", "Measure", "straighten", "Click two points to measure between them", () -> measure(false))
            .button("bullseye", "Bullseye", "adjust", "Click the centre, then the edge", () -> draw(Drawings.Kind.RANGE_RING, false))
            .button("rbcircle", "R&B Circle", "trip_origin", "Click the centre, then the edge",
                () -> draw(Drawings.Kind.RANGE_RING, false))
            .button("drifter", "Drifter", "sailing", LATER, () -> { })
            .button("bloodhound", "Bloodhound", "pets", "Live range and bearing to an item as either moves; click again to stop",
                this::bloodhound);

        ribbon.tab("Help")
            .button("about", "About", "info", "About " + Product.NAME, this::about)
            .button("glinfo", "OpenGL Info", "memory", "The renderer the globes use", () ->
                JOptionPane.showMessageDialog(this, app.engine == null ? "The globe did not start." : app.engine.rendererInfo()
                    + "\n\n" + tileTraffic(app.engine.networkStats()), "OpenGL Info", JOptionPane.INFORMATION_MESSAGE))
            .button("help", Product.NAME + " Help", "help", LATER, () -> { })
            .button("report", "Report Issue", "report", LATER, () -> { });

        ribbon.tab("Digital Pointer")
            .button("mark", "Mark", "close", "Click the globe to put a red X there; only you see it", this::mark)
            .button("dp1", "DP1", "my_location", LATER, () -> { })
            .button("dp2", "DP2", "my_location", LATER, () -> { })
            .button("dp3", "DP3", "my_location", LATER, () -> { })
            .button("placereds", "Place Reds", "diamond", "Each click places a hostile point; Esc to stop", this::placeReds)
            .button("localdp", "Local DP", "public", "Type a position to point at in your own workspaces only", this::localPointer);

        ribbon.select("Home");
        for (String id : List.of("imageryfiles", "modelfiles", "elevationfiles", "image",
            "shp", "mapset", "terrain", "addfav", "managefav", "rangefan", "plugins", "drifter", "help",
            "report", "dp1", "dp2", "dp3", "importCSV", "importGPX", "importNMEA", "importRML",
            "exportCSV", "exportGPX", "exportNMEA", "exportRML")) {
            ribbon.setEnabled(id, false);
        }
        app.docks.addListener((id, open) -> {
            if (id.equals("maps")) {
                ribbon.setLit("maps2", open);
            }
        });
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

    // starts a Draw tab tool on the focused globe; the finished shape joins the shared drawings
    private void draw(Drawings.Kind kind, boolean freehand) {
        globe().ifPresent(g -> {
            String prompt = switch (kind) {
                case POLYLINE, POLYGON -> freehand ? "Drag to draw. Release to finish."
                    : "Click each point. Double click or Enter to finish. Esc to cancel.";
                case LABEL -> "Click where the text goes.";
                case ELLIPSE -> "Click the centre, then one radius, then the other.";
                default -> "Click the first point, then the second.";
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
                addDrawn(kind, freehand, pts, title, SHAPE_COLOUR);
            });
        });
    }

    // Range & Bearing ▸ Bloodhound: from our own position, or a clicked item while ours is not set, to a clicked item
    private void bloodhound() {
        if (app.drawings.bloodhound().isPresent()) {
            app.drawings.setBloodhound(null);
            app.notify("Bloodhound stopped");
            return;
        }
        globe().ifPresent(g -> {
            if (app.self.position() != null) {
                g.armPickItem("Bloodhound: click the item to track. Esc to cancel.", to -> startBloodhound(null, to));
            } else {
                g.armPickItem("Bloodhound: click the item to track from. Esc to cancel.",
                    from -> g.armPickItem("Bloodhound: now click the item to track.", to -> startBloodhound(from, to)));
            }
        });
    }

    private void startBloodhound(MapItem from, MapItem to) {
        if (from != null && from.uid().equals(to.uid())) {
            app.notify("Bloodhound needs two different items.");
            return;
        }
        app.drawings.setBloodhound(new Drawings.Bloodhound(from == null ? null : from.uid(), to.uid()));
        app.notify("Bloodhound on " + to.title() + (from == null ? " from your position" : " from " + from.title())
            + ". Click Bloodhound again to stop.");
    }

    // Range & Bearing Measure leaves an R&B arrow that can be sent; Dynamic Measure's line is gone once
    // the tool is used again, as in TAKX
    private void measure(boolean dynamic) {
        globe().ifPresent(g -> g.armDraw(Drawings.Kind.MEASURE, false, "Click the start, then the end. Esc to cancel.",
            pts -> {
                if (dynamic) {
                    app.drawings.clear(Drawings.Kind.MEASURE);
                    app.drawings.add(Drawings.Kind.MEASURE, null, pts, MEASURE_COLOUR);
                } else {
                    addDrawn(Drawings.Kind.MEASURE, false, pts, shapeName(Drawings.Kind.MEASURE, false), MEASURE_COLOUR);
                }
            }));
    }

    // a finished drawing becomes one of our items, written as ATAK writes it, so it lists in Overlays and
    // goes to other clients with Send as CoT
    private void addDrawn(Drawings.Kind kind, boolean freehand, List<GeoPoint> pts, String title, Color colour) {
        DrawnShapes.toCot(java.util.UUID.randomUUID().toString(), kind, freehand, pts, title, colour,
                app.comms.identity(), Instant.now())
            .ifPresent(e -> app.store.put(MapItem.from(e, MapItem.Origin.MINE)));
    }

    // ATAK's default names, numbered per tool: Drawing Circle 1, Rectangle 1, Shape 1, R&B 1 ...
    private String shapeName(Drawings.Kind kind, boolean freehand) {
        String base = switch (kind) {
            case CIRCLE -> "Drawing Circle";
            case RECTANGLE, SQUARE -> "Rectangle";
            case ELLIPSE -> "Ellipse";
            case RANGE_RING -> "R&B Circle";
            case ARROW, MEASURE -> "R&B";
            default -> freehand && kind == Drawings.Kind.POLYLINE ? "Freehand" : "Shape";
        };
        return base + " " + shapeCounts.merge(base, 1, Integer::sum);
    }

    // what each wedge of the radial menu does for the item it was opened on
    private void radial(String action, MapItem item, GlobePane g) {
        switch (action) {
            case "send" -> {
                if (item.lastEvent() != null) {
                    app.comms.publish(item.lastEvent());
                    app.notify("Sent " + item.title());
                }
            }
            case "keepinview", "centeron" -> {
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
                p -> app.drawings.add(Drawings.Kind.MEASURE, null, List.of(item.position(), p), MEASURE_COLOUR));
            case "hide" -> {
                app.store.setHidden(item.uid(), true);
                app.notify(item.title() + " hidden. Show it again from Overlays.");
            }
            case "delete" -> {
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
            default -> app.notify(action + ": " + LATER);
        }
    }

    // Center On and Keep in View: recentres the globe each second on the item it follows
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

    // Navigation Lock's main button: lock or unlock all navigation on the focused globe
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

    private JPopupMenu mapsMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem layers = new JMenuItem("Maps & Layers", Icons.get("map", 16));
        layers.addActionListener(e -> app.docks.setOpen("maps", true));
        JMenuItem favs = new JMenuItem("Favorites", Icons.get("stars", 16));
        favs.setEnabled(false);
        favs.setToolTipText(LATER);
        m.add(layers);
        m.add(favs);
        return m;
    }

    private JPopupMenu selectMenu() {
        JPopupMenu m = new JPopupMenu();
        for (String[] s : new String[][] {{"Rectangle", "rectangle"}, {"Polygon", "pentagon"}, {"Lasso", "gesture"}}) {
            JMenuItem item = new JMenuItem(s[0], Icons.get(s[1], 16));
            item.setEnabled(false);
            item.setToolTipText(LATER);
            m.add(item);
        }
        return m;
    }

    // Digital Pointer ▸ Mark: a red X only on our own globes, not shared
    private void mark() {
        globe().ifPresent(g -> g.armPick("Click the globe to place a mark", p -> {
            app.store.remove("local-mark");
            app.store.put(localItem("local-mark", "Mark", "b-m-p-s-m", p));
        }));
    }

    // Digital Pointer ▸ Place Reds: each click drops and shares a hostile point until Esc
    private void placeReds() {
        globe().ifPresent(this::armRed);
    }

    // re-arms after every drop so the user can keep clicking
    private void armRed(GlobePane g) {
        g.armPick("Click the globe to place red markers. Esc to stop.", p -> {
            PointDropperPane.drop(app, Affiliation.HOSTILE, "", p);
            armRed(g);
        });
    }

    // Digital Pointer ▸ Local DP: a pointer at a typed position, on our globes only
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
            JOptionPane.showMessageDialog(this, "Cannot read that position.", "Place Local DP", JOptionPane.WARNING_MESSAGE);
        }
    }

    private static MapItem localItem(String uid, String title, String type, GeoPoint p) {
        Instant now = Instant.now();
        XmlElement detail = new XmlElement("detail", Map.of(), List.of(XmlElement.of("contact", Map.of("callsign", title))), "");
        CotEvent e = new CotEvent(uid, type, "h-e", now, now, now.plusSeconds(86_400), p.latitude(), p.longitude(),
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
        return MapItem.from(e, MapItem.Origin.MINE);
    }

    // the application menu behind the ≡ button, in TAKX's order
    private JPopupMenu appMenu() {
        JPopupMenu m = new JPopupMenu();
        // projects: what is on the map is saved on its own; these switch and copy project files
        Runnable[] project = {() -> app.projects.newProject(this), () -> app.projects.open(this), app.projects::save,
            () -> app.projects.saveAs(this)};
        String[][] projectItems = {{"New", "add"}, {"Open", "folder_open"}, {"Save", "download"}, {"Save As", "download"}};
        for (int i = 0; i < projectItems.length; i++) {
            JMenuItem item = new JMenuItem(projectItems[i][0], Icons.get(projectItems[i][1], 16));
            Runnable action = project[i];
            item.addActionListener(e -> action.run());
            m.add(item);
        }
        for (String[] s : new String[][] {{"Package", "inventory_2"}, {"Project Cleaner", "cleaning_services"}}) {
            JMenuItem item = new JMenuItem(s[0], Icons.get(s[1], 16));
            item.setEnabled(false);
            item.setToolTipText(LATER);
            m.add(item);
        }
        JMenuItem clear = new JMenuItem("Clear Content", Icons.get("delete", 16));
        clear.addActionListener(e -> clearContent());
        m.add(clear);
        m.addSeparator();
        JMenu shot = new JMenu("Screen Shot");
        JMenuItem globeShot = new JMenuItem("Focused workspace");
        globeShot.addActionListener(e -> screenShot());
        shot.add(globeShot);
        m.add(shot);
        m.addSeparator();
        for (String[] s : new String[][] {{"Project Settings", "settings"}, {"Plugin Preferences", "extension"}}) {
            JMenuItem item = new JMenuItem(s[0], Icons.get(s[1], 16));
            item.setEnabled(false);
            item.setToolTipText(LATER);
            m.add(item);
        }
        JMenuItem settings = new JMenuItem("Settings", Icons.get("settings", 16));
        settings.addActionListener(e -> app.docks.setOpen("settings", true));
        m.add(settings);
        JMenuItem quit = new JMenuItem("Quit", Icons.get("close", 16));
        quit.addActionListener(e -> quit());
        m.add(quit);
        return m;
    }

    // Clear Content: removes received items and all drawings; our own markers stay
    private void clearContent() {
        int ok = JOptionPane.showConfirmDialog(this, "Remove everything received from others, imported files and all drawings?",
            "Clear Content", JOptionPane.OK_CANCEL_OPTION);
        if (ok != JOptionPane.OK_OPTION) {
            return;
        }
        app.store.all().stream().filter(i -> i.origin() != MapItem.Origin.MINE).map(MapItem::uid).toList()
            .forEach(app.store::remove);
        app.drawings.all().forEach(s -> app.drawings.remove(s.uid()));
        app.files.clear();
    }

    // Screen Shot ▸ Focused globe: saves the globe as it looks now to the Pictures folder
    private void screenShot() {
        GlobePane g = app.activeGlobe();
        if (g == null) {
            return;
        }
        BufferedImage img = new BufferedImage(g.getWidth(), g.getHeight(), BufferedImage.TYPE_INT_RGB);
        g.paint(img.getGraphics());
        String name = Product.NAME.replace(' ', '_') + "_" + DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss",
            Locale.ROOT).withZone(ZoneOffset.UTC).format(Instant.now()) + ".png";
        Path dir = Path.of(System.getProperty("user.home"), "Pictures");
        try {
            Files.createDirectories(dir);
            ImageIO.write(img, "png", dir.resolve(name).toFile());
            app.notify("Screen shot saved to " + dir.resolve(name));
        } catch (java.io.IOException e) {
            app.notify("Screen shot failed: " + e.getMessage());
        }
    }

    private void about() {
        JOptionPane.showMessageDialog(this, Product.NAME + " " + Product.VERSION + "\n" + Product.ORGANIZATION
            + "\n\nGlobe: Cesium Native 0.66 with an OpenGL 4.1 renderer\n"
            + "Offline backdrop: NASA Blue Marble\n"
            + (app.engine == null ? "" : app.engine.rendererInfo()), "About " + Product.NAME,
            JOptionPane.INFORMATION_MESSAGE);
    }

    // what the globes fetched this session, so the cache's saving is visible: requests, network and cache
    private static String tileTraffic(long[] s) {
        return String.format(java.util.Locale.ROOT, "Map tiles this session: %,d requests, %,d from the network (%.1f MB),"
            + " %,d from the disk cache", s[0], s[1], s[2] / 1048576.0, Math.max(0, s[0] - s[1]));
    }

    // TAK Network Status in the status bar: grey with no servers, green if any is connected, red otherwise
    private void updateNetwork() {
        var servers = app.comms.servers().values();
        status.setNetwork(servers.isEmpty() ? StatusBar.Network.NONE
            : servers.stream().anyMatch(c -> c.state() == TakServerConnection.State.CONNECTED)
            ? StatusBar.Network.UP : StatusBar.Network.DOWN);
        if (app.comms.mesh().state() == MeshTransport.State.FAILED) {
            app.notify("Mesh could not start: " + app.comms.mesh().failure());
        }
    }

    // the fullscreen button on each globe, F11 and Esc: the workspaces with their tabs and on-map controls
    // fill the screen, and the ribbon, side panes and status bar step aside until it is pressed again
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

    public void quit() {
        app.projects.saveNow();
        dispose();
        Main.shutdown(app);
    }
}
