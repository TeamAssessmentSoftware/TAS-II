package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import sa.app.AppContext;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;

/**
 * TAKX panes whose features come in later phases. Each shows the same controls TAKX shows, greyed,
 * so the layout and workflow are in place; the tooltips say the feature is still to come.
 * Order of work: docs/TAKX-PARITY.md.
 */
public final class LayoutPanes {

    private LayoutPanes() {
    }

    /** Elevation Tools: TAKX's HeatMap, Viewshed and Contours tabs. */
    public static JComponent elevationTools() {
        JTabbedPane tabs = new JTabbedPane();
        JPanel heat = PaneKit.column();
        JCheckBox show = new JCheckBox("Show HeatMap");
        show.setEnabled(false);
        heat.add(PaneKit.row(show));
        for (String s : new String[] {"Intensity", "Saturation", "Value"}) {
            JSlider slider = new JSlider();
            slider.setEnabled(false);
            heat.add(PaneKit.row(new JLabel(s), slider));
        }
        tabs.addTab("HeatMap", heat);
        tabs.addTab("Viewshed", PaneKit.hint(PaneKit.LATER));
        tabs.addTab("Contours", PaneKit.hint(PaneKit.LATER));
        return PaneKit.pane(null, tabs);
    }

    /** Routes: + Add and the list of routes. */
    public static JComponent routes() {
        return PaneKit.pane(PaneKit.toolbar(PaneKit.tool("add", null, "Add a route", null)), PaneKit.table("Name"));
    }

    /** Chats: search, new chat and new group chat. */
    public static JComponent chats() {
        JTextField search = new JTextField(10);
        search.setEnabled(false);
        return PaneKit.pane(PaneKit.toolbar(new JLabel(Icons.get("search", 16)), search,
            PaneKit.tool("person", null, "New chat", null), PaneKit.tool("groups", null, "New group chat", null)),
            PaneKit.table("Conversation", "Last message"));
    }

    /** Playback, in the bottom dock: transport controls and a timeline. */
    public static JComponent playback() {
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
        controls.setOpaque(false);
        for (String[] b : new String[][] {{"play_arrow", "Play"}, {"pause", "Pause"}, {"stop", "Stop"},
            {"skip_previous", "Start"}, {"skip_next", "End"}, {"fast_forward", "Speed"}}) {
            controls.add(PaneKit.tool(b[0], null, b[1], null));
        }
        JComboBox<String> speed = new JComboBox<>(new String[] {"1x", "2x", "4x", "8x", "16x"});
        speed.setEnabled(false);
        controls.add(speed);
        JSlider timeline = new JSlider();
        timeline.setEnabled(false);
        JPanel body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        body.add(timeline, BorderLayout.NORTH);
        body.add(new JLabel("Devices"), BorderLayout.WEST);
        return PaneKit.pane(controls, body);
    }

    /** Devices: the list of attached devices and receivers, with GPS (NMEA) ready to add. */
    public static JComponent devices() {
        JComboBox<String> show = new JComboBox<>(new String[] {"Devices"});
        JPanel top = PaneKit.column();
        top.add(PaneKit.row(new JLabel("Show:"), show));
        top.add(PaneKit.toolbar(PaneKit.tool("add", null, "Add a device", null)));
        JLabel gps = new JLabel("GPS (NMEA)", Icons.get("satellite_alt", 32), JLabel.CENTER);
        gps.setVerticalTextPosition(JLabel.BOTTOM);
        gps.setHorizontalTextPosition(JLabel.CENTER);
        gps.setEnabled(false);
        JPanel tiles = new JPanel(new FlowLayout(FlowLayout.LEFT));
        tiles.setOpaque(false);
        tiles.add(gps);
        return PaneKit.pane(top, tiles);
    }

    /** Files: files attached to this project. */
    public static JComponent files() {
        return PaneKit.pane(PaneKit.toolbar(PaneKit.tool("add", null, "Attach a file", null)),
            PaneKit.table("Type", "Name"));
    }

    /** Sensor Feeds: video and sensor streams, with import and export. */
    public static JComponent sensorFeeds() {
        return PaneKit.pane(PaneKit.toolbar(PaneKit.tool("add", null, "Add a feed", null),
            PaneKit.tool("open_in_new", null, "Export feeds", null), PaneKit.tool("upload_file", null, "Import feeds", null)),
            PaneKit.table("Name", "State"));
    }

    /** Media: photos, audio and video, with add, edit, remove and send. */
    public static JComponent media() {
        return PaneKit.pane(PaneKit.toolbar(PaneKit.tool("add", null, "Add media", null),
            PaneKit.tool("edit", null, "Edit", null), PaneKit.tool("remove", null, "Remove", null),
            PaneKit.tool("send", null, "Send", null), PaneKit.tool("cloud_upload", null, "Upload", null)),
            PaneKit.table("Type", "Name"));
    }

    /** Data Packages: build, download from a TAK Server, list and import. */
    public static JComponent dataPackages() {
        return PaneKit.pane(PaneKit.toolbar(PaneKit.tool("add", null, "New data package", null),
            PaneKit.tool("cloud_download", null, "Download from TAK Server", null),
            PaneKit.tool("table_rows", null, "Transfer log", null), PaneKit.tool("folder_open", null, "Import", null)),
            PaneKit.table("Name", "Modified By", "Size"));
    }

    /** Data Sync: TAK Server feeds (missions) to subscribe to. */
    public static JComponent dataSync() {
        JTextField search = new JTextField(8);
        search.setEnabled(false);
        JComboBox<String> servers = new JComboBox<>(new String[] {"<All servers>"});
        servers.setEnabled(false);
        JComboBox<String> status = new JComboBox<>(new String[] {"Feed Status"});
        status.setEnabled(false);
        return PaneKit.pane(PaneKit.toolbar(search, PaneKit.tool("add", "Create Feed", "Create a feed", null), servers,
            status), PaneKit.table("Feed", "Items", "Subscribed"));
    }

    /** 2525: browse MIL-STD-2525 symbols by category to place them. */
    public static JComponent tacGraphics() {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("2525");
        for (String c : new String[] {"Emergency Management Symbols", "METOC", "Signals Intelligence",
            "Stability Operations", "Tactical Graphics", "Warfighting Symbology"}) {
            root.add(new DefaultMutableTreeNode(c));
        }
        JTree tree = new JTree(root);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        JTextField search = new JTextField(8);
        search.setEnabled(false);
        JComboBox<String> shape = new JComboBox<>(new String[] {"Any"});
        shape.setEnabled(false);
        JPanel top = PaneKit.column();
        top.add(PaneKit.row(new JLabel("Search"), search, new JLabel("Shape Filter"), shape));
        return PaneKit.pane(top, new JScrollPane(tree));
    }

    /** Tracks: breadcrumb trails, starting with our own position marker. */
    public static JComponent tracks(AppContext app) {
        JLabel self = new JLabel("Self Location Marker", Icons.get("navigation", 18), JLabel.LEFT);
        JLabel count = new JLabel("0 tracks");
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.add(self, BorderLayout.WEST);
        row.add(count, BorderLayout.EAST);
        return PaneKit.pane(row, PaneKit.hint("Track recording: " + PaneKit.LATER));
    }

    /** MultiSelector Tool: select many items on the globe by rectangle, polygon or lasso. */
    public static JComponent multiSelector() {
        JLabel title = new JLabel("Select items with Home ▸ Select");
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        return PaneKit.pane(PaneKit.row(title), PaneKit.table("Name", "Type"));
    }
}
