package sa.app;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.swing.JFrame;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.WindowConstants;
import sa.app.dialogs.GoToDialog;
import sa.app.dialogs.SettingsDialog;
import sa.app.globe.GlobePane;
import sa.app.maps.MapCatalog;
import sa.app.panes.ConnectionsPane;
import sa.app.panes.ContactsPane;
import sa.app.panes.MapsPane;
import sa.app.panes.NotificationsPane;
import sa.app.panes.OverlaysPane;
import sa.app.panes.PointDropperPane;
import sa.app.panes.PropertiesPane;
import sa.app.ui.Icons;
import sa.app.ui.StatusBar;
import sa.app.ui.Theme;
import sa.app.ui.dock.Pane;
import sa.app.ui.ribbon.Ribbon;
import sa.core.coord.CoordFormat;
import sa.net.MeshTransport;

/** The main window: ribbon, docks, the globe workspace and the status bar, laid out as TAKX lays them out. */
public final class MainFrame extends JFrame {

    private static final String LATER = "Not built yet: it arrives in a later phase (docs/PLAN.md)";

    private final AppContext app;
    private final Ribbon ribbon;
    private final StatusBar status;

    public MainFrame(AppContext app) {
        super(Product.NAME);
        this.app = app;
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(900, 560));
        setIconImages(List.of(
            ((com.formdev.flatlaf.extras.FlatSVGIcon) Icons.get("public", 64, Theme.palette().accent())).getImage()));

        status = new StatusBar(CoordFormat.valueOf(app.settings.get(Settings.COORD_FORMAT, "MGRS")), f -> {
            app.settings.set(Settings.COORD_FORMAT, f.name());
            app.workspace.globes().forEach(g -> g.setCoordFormat(f));
        }, () -> app.docks.toggle("notifications"));
        app.addNoteListener(() -> {
            status.notifyCount(app.notes().size());
            app.notes().stream().findFirst().ifPresent(n -> status.flash(n.text()));
        });

        registerPanes();
        ribbon = new Ribbon(Ribbon.appMenuButton(this::appMenu), null);
        buildRibbon();
        app.docks.addListener((id, open) -> ribbon.setLit(id, open));

        app.workspace.onGlobe(g -> {
            g.setCoordFormat(status.format());
            g.addPointerListener(where -> status.pointer(where, where.flatMap(g::fromSelf)));
            if (g.view() != null) {
                app.layers.attach(g);
            }
        });
        app.workspace.onChange(() -> {
            boolean two = app.workspace.globes().size() > 1;
            ribbon.setEnabled("newglobe", !two);
            ribbon.setEnabled("closeglobe", two);
            ribbon.setEnabled("split", two);
            ribbon.setEnabled("link", two);
            ribbon.setLit("link", app.workspace.isLinked());
            ribbon.setLit("split", app.workspace.isVertical());
            GlobePane a = app.activeGlobe();
            ribbon.setLit("navlock", a != null && a.controller() != null && a.controller().isLocked());
        });
        app.comms.addStatusListener(this::updateLights);

        JPanel centre = new JPanel(new BorderLayout());
        centre.add(app.docks.side(Pane.Side.LEFT), BorderLayout.WEST);
        centre.add(app.workspace, BorderLayout.CENTER);
        centre.add(app.docks.side(Pane.Side.RIGHT), BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout());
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
        updateLights();
    }

    public Ribbon ribbon() {
        return ribbon;
    }

    private void registerPanes() {
        app.docks.register(new Pane("overlays", "Overlays", "layers", Pane.Side.LEFT, () -> OverlaysPane.create(app)));
        app.docks.register(new Pane("maps", "Maps", "map", Pane.Side.LEFT, () -> MapsPane.create(app)));
        app.docks.register(new Pane("contacts", "Contacts", "group", Pane.Side.RIGHT, () -> ContactsPane.create(app)));
        app.docks.register(new Pane("pointdropper", "Point Dropper", "add_location_alt", Pane.Side.RIGHT,
            () -> PointDropperPane.create(app)));
        app.docks.register(new Pane("properties", "Properties", "settings", Pane.Side.RIGHT,
            () -> PropertiesPane.create(app)));
        app.docks.register(new Pane("connections", "Connections", "lan", Pane.Side.RIGHT,
            () -> ConnectionsPane.create(app)));
        app.docks.register(new Pane("notifications", "Notifications", "notifications", Pane.Side.RIGHT,
            () -> NotificationsPane.create(app)));
    }

    private void buildRibbon() {
        ribbon.tab("Home")
            .toggle("navlock", "Navigation Lock", "lock", "Lock the active globe so it cannot be moved by accident",
                on -> Optional.ofNullable(app.activeGlobe()).map(GlobePane::controller).ifPresent(c -> c.setLocked(on)))
            .button("newglobe", "New Globe", "public", "Open a second globe beside the first", app.workspace::addGlobe)
            .separator()
            .toggle("overlays", "Overlays", "layers", "Everything on the map, grouped", on -> app.docks.setOpen("overlays", on))
            .split("maps", "Maps & Favorites", "map", "Imagery, terrain and 3D layers for each globe",
                () -> app.docks.toggle("maps"), this::quickMaps)
            .button("elevation", "Elevation Tools", "landscape_2", LATER, () -> { })
            .button("select", "Select", "select", LATER, () -> { })
            .separator()
            .button("emergency", "Emergency", "sos", LATER, () -> { })
            .separator()
            .toggle("pointdropper", "Point Dropper", "add_location_alt", "Place points by clicking or typing a position",
                on -> app.docks.setOpen("pointdropper", on))
            .button("draw", "Draw", "draw", "Drawing tools", () -> ribbon.select("Draw"))
            .button("routes", "Routes", "route", LATER, () -> { })
            .button("goto", "Go To Location", "near_me", "Fly to a position (Ctrl+F)", () -> GoToDialog.show(this, app))
            .button("citysearch", "City Search", "search", LATER, () -> { })
            .separator()
            .button("chat", "Chat", "chat", LATER, () -> { })
            .toggle("contacts", "Contacts", "group", "TAK users on the mesh and servers", on -> app.docks.setOpen("contacts", on))
            .button("playback", "Playback", "history", LATER, () -> { })
            .button("devices", "Devices", "mobile", LATER, () -> { })
            .button("files", "Files", "description", LATER, () -> { })
            .toggle("properties", "Properties", "settings", "Details of the selected item",
                on -> app.docks.setOpen("properties", on))
            .separator()
            .toggle("connections", "Connections", "lan", "Mesh and TAK Server connections",
                on -> app.docks.setOpen("connections", on))
            .button("media", "Media", "perm_media", LATER, () -> { })
            .button("takserver", "TAK Server", "dns", "Connect to a TAK Server", () -> app.docks.setOpen("connections", true))
            .button("datapackages", "Data Packages", "package_2", LATER, () -> { })
            .button("datasync", "Data Sync", "sync", LATER, () -> { })
            .button("tacgraphics", "Tac Graphics", "military_tech", LATER, () -> { })
            .separator()
            .button("tracks", "Tracks", "timeline", LATER, () -> { })
            .toggle("notifications", "Notifications", "notifications", "Messages the app raised",
                on -> app.docks.setOpen("notifications", on))
            .button("eventlog", "Event Log", "receipt_long", LATER, () -> { })
            .button("sysmsg", "System Messages", "feedback", LATER, () -> { });

        ribbon.tab("Connect")
            .toggle("mesh", "Mesh", "wifi_tethering", "Mesh SA on the local network",
                on -> {
                    app.comms.setMeshEnabled(on);
                    app.settings.set(Settings.MESH_ENABLED, Boolean.toString(on));
                })
            .button("takserver2", "TAK Server", "dns", "Connect to a TAK Server", () -> app.docks.setOpen("connections", true));
        ribbon.setLit("mesh", app.comms.mesh().state() == MeshTransport.State.RUNNING);

        ribbon.tab("Devices")
            .button("setloc", "Set My Location", "my_location", "Click the map to set where you are",
                () -> Optional.ofNullable(app.activeGlobe()).ifPresent(g ->
                    g.armPick("Click on the map to set your location", app.self::setManualPosition)))
            .button("clearloc", "Clear My Location", "location_on", "Forget the location you set", app.self::clearPosition)
            .button("gps", "GPS Receivers", "satellite_alt", LATER, () -> { });

        ribbon.tab("Maps")
            .toggle("maps2", "Maps", "map", "Imagery, terrain and 3D layers", on -> app.docks.setOpen("maps", on))
            .menu("live", "Live Satellite", "satellite_alt", "Live satellite imagery from NASA GIBS", this::liveMenu)
            .button("addmap", "Add Map", "cloud", "Add an XYZ, WMS, WMTS, TMS or 3D Tiles layer",
                () -> sa.app.dialogs.AddLayerDialog.show(this, app))
            .separator()
            .button("favorites", "Favorites", "star", LATER, () -> { })
            .button("imageryfiles", "Imagery Files", "image", LATER, () -> { })
            .button("kml", "KML/KMZ", "upload_file", LATER, () -> { })
            .button("shp", "Shapefile", "shapes", LATER, () -> { });

        ribbon.tab("Attachments")
            .button("audio", "Audio", "mic", LATER, () -> { })
            .button("photo", "Photo", "photo_camera", LATER, () -> { })
            .button("video", "Video", "videocam", LATER, () -> { })
            .separator()
            .button("file", "File", "attach_file", LATER, () -> { });

        ribbon.tab("Data")
            .button("import", "Import", "upload", LATER, () -> { })
            .separator()
            .button("export", "Export", "download", LATER, () -> { });

        ribbon.tab("Draw")
            .button("arrow", "Arrow", "north_east", LATER, () -> { })
            .button("polyline", "Polyline", "polyline", LATER, () -> { })
            .button("freehand", "Freehand", "gesture", LATER, () -> { })
            .button("square", "Square", "square", LATER, () -> { })
            .button("rectangle", "Rectangle", "rectangle", LATER, () -> { })
            .button("polygon", "Polygon", "pentagon", LATER, () -> { })
            .button("circle", "Circle", "circle", LATER, () -> { })
            .button("ellipse", "Ellipse", "radio_button_unchecked", LATER, () -> { })
            .separator()
            .button("textbox", "Text Box", "text_fields", LATER, () -> { })
            .button("label", "Label", "label", LATER, () -> { })
            .button("rangerings", "Range Rings", "track_changes", LATER, () -> { })
            .separator()
            .toggle("properties2", "Properties", "settings", "Details of the selected item",
                on -> app.docks.setOpen("properties", on));

        ribbon.tab("View")
            .button("heading", "Default Heading", "explore", "Turn the active globe north up",
                () -> Optional.ofNullable(app.activeGlobe()).map(GlobePane::controller).ifPresent(c -> c.resetHeading()))
            .button("tilt", "Default Tilt", "3d_rotation", "Look straight down",
                () -> Optional.ofNullable(app.activeGlobe()).map(GlobePane::controller).ifPresent(c -> c.resetTilt()))
            .separator()
            .button("newglobe2", "New Globe", "public", "Open a second globe beside the first", app.workspace::addGlobe)
            .button("closeglobe", "Close Globe 2", "close", "Close the second globe",
                () -> app.workspace.globes().stream().skip(1).findFirst().ifPresent(app.workspace::closeGlobe))
            .toggle("split", "Stack Globes", "horizontal_split", "Put the globes one above the other",
                app.workspace::setVertical)
            .toggle("link", "Link Globes", "link", "Move both globes together", app.workspace::setLinked);

        ribbon.tab("Plugins")
            .button("apps", "Apps", "widgets", LATER, () -> { })
            .separator()
            .button("plugins", "Plugin Manager", "extension", LATER, () -> { });

        ribbon.tab("Range & Bearing")
            .button("dynmeasure", "Dynamic Measure", "straighten", LATER, () -> { })
            .button("measure", "Measure", "straighten", LATER, () -> { })
            .button("bullseye", "Bullseye", "adjust", LATER, () -> { })
            .button("rbcircle", "R&B Circle", "trip_origin", LATER, () -> { })
            .button("drifter", "Drifter", "sailing", LATER, () -> { })
            .button("bloodhound", "Bloodhound", "pets", LATER, () -> { });

        ribbon.tab("Help")
            .button("about", "About", "info", "About " + Product.NAME, this::about)
            .button("glinfo", "OpenGL Info", "memory", "The renderer the globes use", () ->
                JOptionPane.showMessageDialog(this, app.engine == null ? "The globe did not start." : app.engine.rendererInfo(),
                    "OpenGL Info", JOptionPane.INFORMATION_MESSAGE));

        ribbon.select("Home");
        for (String id : List.of("elevation", "select", "emergency", "routes", "citysearch", "chat", "playback",
            "devices", "files", "media", "datapackages", "datasync", "tacgraphics", "tracks", "eventlog", "sysmsg",
            "gps", "favorites", "imageryfiles", "kml", "shp", "audio", "photo", "video", "file", "import", "export",
            "arrow", "polyline", "freehand", "square", "rectangle", "polygon", "circle", "ellipse", "textbox", "label",
            "rangerings", "apps", "plugins", "dynmeasure", "measure", "bullseye", "rbcircle", "drifter", "bloodhound")) {
            ribbon.setEnabled(id, false);
        }
        // toggles that mirror the same pane light together
        app.docks.addListener((id, open) -> {
            if (id.equals("maps")) {
                ribbon.setLit("maps2", open);
            }
            if (id.equals("properties")) {
                ribbon.setLit("properties2", open);
            }
        });
        getRootPane().registerKeyboardAction(e -> GoToDialog.show(this, app),
            javax.swing.KeyStroke.getKeyStroke("control F"), javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private JPopupMenu quickMaps() {
        JPopupMenu m = new JPopupMenu();
        for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
            if (e.kind() != MapCatalog.Kind.IMAGERY) {
                continue;
            }
            JMenuItem item = new JMenuItem(e.name());
            boolean keyed = e.keySetting() != null && app.settings.get(e.keySetting(), "").isBlank();
            item.setEnabled(!keyed && !app.layers.has(e.id()));
            item.addActionListener(a -> app.layers.addCatalog(e.id()));
            m.add(item);
        }
        return m;
    }

    private JPopupMenu liveMenu() {
        JPopupMenu m = new JPopupMenu();
        for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
            if (e.kind() != MapCatalog.Kind.OVERLAY) {
                continue;
            }
            JMenuItem item = new JMenuItem(e.name());
            item.setEnabled(!app.layers.has(e.id()));
            item.addActionListener(a -> app.layers.addCatalog(e.id()));
            m.add(item);
        }
        return m;
    }

    private JPopupMenu appMenu() {
        JPopupMenu m = new JPopupMenu();
        JMenuItem settings = new JMenuItem("Settings", Icons.get("settings", 16));
        settings.addActionListener(e -> SettingsDialog.show(this, app));
        JMenuItem about = new JMenuItem("About", Icons.get("info", 16));
        about.addActionListener(e -> about());
        JMenuItem quit = new JMenuItem("Quit", Icons.get("close", 16));
        quit.addActionListener(e -> quit());
        m.add(settings);
        m.add(about);
        m.addSeparator();
        m.add(quit);
        return m;
    }

    private void about() {
        JOptionPane.showMessageDialog(this, Product.NAME + " " + Product.VERSION + "\n" + Product.ORGANIZATION
            + "\n\nGlobe: Cesium Native 0.66 with an OpenGL 4.1 renderer\n"
            + (app.engine == null ? "" : app.engine.rendererInfo()), "About " + Product.NAME,
            JOptionPane.INFORMATION_MESSAGE);
    }

    private void updateLights() {
        List<StatusBar.Light> lights = new ArrayList<>();
        MeshTransport mesh = app.comms.mesh();
        lights.add(new StatusBar.Light("Mesh", mesh.state() == MeshTransport.State.RUNNING,
            mesh.state() == MeshTransport.State.FAILED ? mesh.failure() : mesh.state().name().toLowerCase()));
        app.comms.servers().values().forEach(c -> lights.add(new StatusBar.Light(c.config().label(),
            c.state() == sa.net.TakServerConnection.State.CONNECTED, c.lastError())));
        status.setLights(lights);
        ribbon.setLit("mesh", mesh.state() == MeshTransport.State.RUNNING);
    }

    public void quit() {
        dispose();
        Main.shutdown(app);
    }
}
