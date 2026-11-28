package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import sa.app.AppContext;
import sa.app.Product;
import sa.app.globe.GlobePane;
import sa.app.globe.Shapes;
import sa.app.maps.FileImport;
import sa.app.model.Drawings;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.CotBuilders;
import sa.core.cot.TakRoutes;
import sa.core.gpx.Gpx;
import sa.core.kml.Kml;

/**
 * Routes: TAKX's route list with + to plan a new one. A new route is clicked out on the focused globe, one
 * checkpoint per click, and stays on this machine until Send; routes other TAK users send list here too.
 */
public final class RoutesPane {

    // the line colours ATAK offers for routes, white first as its default
    private static final String[] COLOUR_NAMES = {"White", "Yellow", "Orange", "Red", "Magenta", "Blue", "Cyan", "Green"};
    private static final int[] COLOURS = {0xFFFFFFFF, 0xFFFFFF00, 0xFFFF7700, 0xFFFF0000, 0xFFFF00FF, 0xFF0000FF,
        0xFF00FFFF, 0xFF00FF00};
    // TAKX names exports Route_Name.DayOfMonth.HHmmss.format, in UTC
    private static final DateTimeFormatter EXPORT_STAMP = DateTimeFormatter.ofPattern("d.HHmmss").withZone(ZoneOffset.UTC);

    private RoutesPane() {
    }

    public static JComponent create(AppContext app) {
        Rows model = new Rows(app);
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setMaxWidth(30);
        table.setFillsViewportHeight(true);
        table.setRowHeight(24);
        // set while the list is rebuilt, so putting the row selection back does not reselect on the map
        boolean[] restoring = {false};
        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            if (e.getValueIsAdjusting() || row < 0 || restoring[0]) {
                return;
            }
            String uid = model.rows.get(row).uid();
            if (!uid.equals(app.store.selected().map(MapItem::uid).orElse(null))) {
                app.store.select(uid);
            }
        });
        // contacts and markers change every few seconds; only route changes rebuild the list. The row follows a
        // route selected on the map, else stays where it was
        app.store.addListener((item, removed) -> {
            if (item != null && !TakRoutes.TYPE.equals(item.cotType())) {
                return;
            }
            String keep = app.store.selected().filter(i -> TakRoutes.TYPE.equals(i.cotType())).map(MapItem::uid)
                .orElse(selected(table, model).map(MapItem::uid).orElse(null));
            restoring[0] = true;
            try {
                model.refresh();
                for (int i = 0; keep != null && i < model.rows.size(); i++) {
                    if (model.rows.get(i).uid().equals(keep)) {
                        table.setRowSelectionInterval(i, i);
                    }
                }
            } finally {
                restoring[0] = false;
            }
        });

        // the buttons act on the selected route; with none selected they say so instead of doing nothing
        JButton goTo = PaneKit.command("Go To", "my_location", () -> chosen(table, model)
            .ifPresent(i -> FileImport.goTo(app, List.of(i))));
        JButton send = PaneKit.command("Send", "send", () -> chosen(table, model).ifPresent(i -> send(app, i)));
        JButton export = PaneKit.command("Export", "download", () -> { });
        export.addActionListener(e -> chosen(table, model).ifPresent(i -> {
            JPopupMenu menu = new JPopupMenu();
            for (String format : new String[] {"GPX", "KML", "KMZ"}) {
                JMenuItem m = new JMenuItem(format);
                m.addActionListener(a -> export(export, i, format.toLowerCase(Locale.ROOT)));
                menu.add(m);
            }
            menu.show(export, 0, export.getHeight());
        }));
        JButton delete = PaneKit.command("Delete", "delete", () -> chosen(table, model).ifPresent(i -> {
            app.store.remove(i.uid());
            if (i.origin() == MapItem.Origin.MINE) {
                app.comms.publish(CotBuilders.delete(i.uid(), Instant.now()));
            }
        }));
        JButton navigate = PaneKit.tool("flag", null, "Navigate along the route", null);
        JButton edit = PaneKit.tool("edit", null, "Edit the route's points", null);

        JPanel centre = new JPanel(new BorderLayout());
        centre.setOpaque(false);
        centre.add(new JScrollPane(table), BorderLayout.CENTER);
        centre.add(PaneKit.toolbar(goTo, send, export, delete, navigate, edit), BorderLayout.SOUTH);
        return PaneKit.pane(PaneKit.toolbar(PaneKit.tool("add", null, "Add a route",
            () -> add(SwingUtilities.getWindowAncestor(table), app, model.rows.size() + 1))), centre);
    }

    private static java.util.Optional<MapItem> selected(JTable table, Rows model) {
        int row = table.getSelectedRow();
        return row < 0 || row >= model.rows.size() ? java.util.Optional.empty() : java.util.Optional.of(model.rows.get(row));
    }

    // the selected route for a button, or a hint when there is none
    private static java.util.Optional<MapItem> chosen(JTable table, Rows model) {
        var r = selected(table, model);
        if (r.isEmpty()) {
            JOptionPane.showMessageDialog(table, "Select a route in the list first.", "Routes", JOptionPane.INFORMATION_MESSAGE);
        }
        return r;
    }

    // + : the route's name and plan first, as TAKX asks, then its checkpoints clicked on the focused globe
    private static void add(Component parent, AppContext app, int number) {
        GlobePane g = app.activeGlobe();
        if (g == null) {
            JOptionPane.showMessageDialog(parent, "Open a workspace first.", "New Route", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JTextField name = new JTextField("Route " + number, 16);
        JComboBox<String> colour = new JComboBox<>(COLOUR_NAMES);
        JComboBox<String> method = new JComboBox<>(new String[] {"Driving", "Walking", "Flying", "Swimming", "Watercraft"});
        JComboBox<String> direction = new JComboBox<>(new String[] {"Infil", "Exfil"});
        JComboBox<String> type = new JComboBox<>(new String[] {"Primary", "Secondary", "Tertiary"});
        JComboBox<String> order = new JComboBox<>(new String[] {"Ascending Check Points", "Descending Check Points"});
        JPanel form = new JPanel(new GridBagLayout());
        int r = 0;
        for (Object[] row : new Object[][] {{"Name", name}, {"Colour", colour}, {"Method", method},
            {"Direction", direction}, {"Type", type}, {"Order", order}}) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = r++;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(3, 0, 3, 10);
            form.add(new JLabel((String) row[0]), c);
            c.gridx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            form.add((Component) row[1], c);
        }
        if (JOptionPane.showConfirmDialog(parent, form, "New Route", JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        String routeName = name.getText().isBlank() ? "Route " + number : name.getText().strip();
        String m = (String) method.getSelectedItem();
        // ATAK writes On Foot for walking and swimming routes and Vehicle for the rest
        String transport = m.equals("Walking") || m.equals("Swimming") ? "On Foot" : "Vehicle";
        TakRoutes.Plan plan = new TakRoutes.Plan(m, (String) direction.getSelectedItem(), (String) type.getSelectedItem(),
            (String) order.getSelectedItem(), transport, (String) direction.getSelectedItem(), TakRoutes.Plan.DEFAULT.prefix());
        int argb = COLOURS[colour.getSelectedIndex()];
        g.armDraw(Drawings.Kind.POLYLINE, false, "Click each checkpoint of " + routeName
            + ". Double click or Enter to finish. Esc to cancel.", pts -> {
                if (pts.size() < 2) {
                    app.notify("A route needs at least two points.");
                    return;
                }
                List<String> names = TakRoutes.names(routeName, pts.size(), plan);
                List<TakRoutes.Point> points = new ArrayList<>();
                for (int i = 0; i < pts.size(); i++) {
                    points.add(new TakRoutes.Point(UUID.randomUUID().toString(), true, names.get(i), pts.get(i)));
                }
                TakRoutes.Route route = new TakRoutes.Route(UUID.randomUUID().toString(), routeName, points, argb, 3f, plan);
                app.store.put(MapItem.from(TakRoutes.write(route, app.comms.identity(), Instant.now()), MapItem.Origin.MINE));
                app.store.select(route.uid());
                app.notify(routeName + " planned: " + points.size() + " checkpoints, "
                    + Shapes.distance(route.lengthMetres()) + ". Send shares it.");
            });
    }

    // our own routes go out with a fresh time so receivers take them as the newest version
    private static void send(AppContext app, MapItem item) {
        var event = item.origin() == MapItem.Origin.MINE
            ? TakRoutes.read(item.lastEvent()).map(r -> TakRoutes.write(r, app.comms.identity(), Instant.now()))
                .orElse(item.lastEvent())
            : item.lastEvent();
        app.comms.publish(event);
        app.notify(item.title() + " sent.");
    }

    // Export ▸ GPX, KML or KMZ, named the way TAKX names route exports
    private static void export(Component parent, MapItem item, String format) {
        TakRoutes.Route r = TakRoutes.read(item.lastEvent()).orElse(null);
        if (r == null) {
            return;
        }
        Instant now = Instant.now();
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Export " + r.name());
        fc.setSelectedFile(new File(r.name().replace(' ', '_') + "." + EXPORT_STAMP.format(now) + "." + format));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path out = fc.getSelectedFile().toPath();
        try {
            switch (format) {
                case "gpx" -> Files.writeString(out, Gpx.route(r, Product.NAME + " " + Product.VERSION, now));
                case "kml" -> Files.writeString(out, Kml.write(r.name(), features(r)));
                default -> Files.write(out, Kml.writeKmz(r.name(), features(r)));
            }
            JOptionPane.showMessageDialog(parent, "Saved " + out, "Export", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(parent, "Could not write " + out + ": " + e.getMessage(), "Export",
                JOptionPane.WARNING_MESSAGE);
        }
    }

    // TAKX's KML for a route: a Navigation folder with the line, 4 px in the route's colour, and each checkpoint
    static List<Kml.Feature> features(TakRoutes.Route r) {
        List<Kml.Feature> f = new ArrayList<>();
        f.add(new Kml.Feature(r.name(), "", "Navigation", Kml.Geometry.LINE, r.line(),
            new Kml.Style(r.colorArgb(), 4f, null, false, null)));
        for (TakRoutes.Point p : r.points()) {
            if (p.checkpoint()) {
                f.add(new Kml.Feature(p.name(), "", "Navigation", Kml.Geometry.POINT, List.of(p.at()),
                    new Kml.Style(null, null, null, true, r.colorArgb())));
            }
        }
        return f;
    }

    // the route list: eye toggle, name, checkpoints and length
    private static final class Rows extends AbstractTableModel {
        private final AppContext app;
        private final List<MapItem> rows = new ArrayList<>();

        Rows(AppContext app) {
            this.app = app;
            refresh();
        }

        void refresh() {
            rows.clear();
            app.store.all().stream().filter(i -> TakRoutes.TYPE.equals(i.cotType())).forEach(rows::add);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 4;
        }

        @Override
        public String getColumnName(int c) {
            return new String[] {"", "Name", "Checkpoints", "Length"}[c];
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int r, int c) {
            return c == 0;
        }

        @Override
        public Object getValueAt(int r, int c) {
            MapItem i = rows.get(r);
            if (c == 0) {
                return !app.store.isHidden(i.uid());
            }
            if (c == 1) {
                return i.title();
            }
            TakRoutes.Route route = TakRoutes.read(i.lastEvent()).orElse(null);
            if (route == null) {
                return "";
            }
            return c == 2 ? Long.toString(route.points().stream().filter(TakRoutes.Point::checkpoint).count())
                : Shapes.distance(route.lengthMetres());
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            if (c == 0) {
                app.store.setHidden(rows.get(r).uid(), !(Boolean) v);
            }
        }
    }
}
