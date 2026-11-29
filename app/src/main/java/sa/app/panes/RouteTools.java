package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Component;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.coord.CoordFormat;
import sa.core.coord.CoordParser;
import sa.core.cot.TakRoutes;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Point editing and checkpoint navigation for a route. */
final class RouteTools {

    /** Distance in meters at which navigation moves on to the next checkpoint. */
    static final double ARRIVED_METERS = 25;

    private RouteTools() {
    }

    /** Opens a table of the route's points to rename, reorder, move, delete or add from the map. */
    static void edit(Component parent, AppContext app, MapItem item) {
        TakRoutes.Route route = TakRoutes.read(item.lastEvent()).orElse(null);
        if (route == null) {
            return;
        }
        List<TakRoutes.Point> points = new ArrayList<>(route.points());
        AbstractTableModel model = new AbstractTableModel() {
            @Override
            public int getRowCount() {
                return points.size();
            }

            @Override
            public int getColumnCount() {
                return 2;
            }

            @Override
            public String getColumnName(int c) {
                return c == 0 ? "Name" : "Location";
            }

            @Override
            public Object getValueAt(int r, int c) {
                TakRoutes.Point p = points.get(r);
                return c == 0 ? p.name() : CoordFormat.MGRS.format(p.at());
            }

            @Override
            public boolean isCellEditable(int r, int c) {
                return true;
            }

            @Override
            public void setValueAt(Object v, int r, int c) {
                TakRoutes.Point p = points.get(r);
                String text = String.valueOf(v).strip();
                if (c == 0 && !text.isEmpty()) {
                    points.set(r, new TakRoutes.Point(p.uid(), p.checkpoint(), text, p.at()));
                } else if (c == 1) {
                    try {
                        points.set(r, new TakRoutes.Point(p.uid(), p.checkpoint(), p.name(), CoordParser.parse(text)));
                    } catch (IllegalArgumentException e) {
                        app.notify("Cannot read that position");
                    }
                }
                fireTableRowsUpdated(r, r);
            }
        };
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Edit " + route.name());
        d.setModalityType(java.awt.Dialog.ModalityType.MODELESS);
        JButton up = PaneKit.tool("arrow_upward", null, "Move up", () -> move(table, model, points, -1));
        JButton down = PaneKit.tool("arrow_downward", null, "Move down", () -> move(table, model, points, 1));
        JButton remove = PaneKit.tool("remove", null, "Delete the point", () -> {
            int r = table.getSelectedRow();
            if (r >= 0 && points.size() > 2) {
                points.remove(r);
                model.fireTableDataChanged();
            } else if (r >= 0) {
                app.notify("A route needs at least two points");
            }
        });
        JButton add = PaneKit.tool("add_location", null, "Add a point from the map after the selected one", () -> {
            if (app.activeGlobe() == null) {
                return;
            }
            app.activeGlobe().armPick("Click where the new point goes. Esc to cancel.", p -> {
                int at = table.getSelectedRow() < 0 ? points.size() : table.getSelectedRow() + 1;
                points.add(at, new TakRoutes.Point(UUID.randomUUID().toString(), true, "CP" + (points.size() + 1), p));
                model.fireTableDataChanged();
                table.setRowSelectionInterval(at, at);
            });
        });
        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            if (table.isEditing()) {
                table.getCellEditor().stopCellEditing();
            }
            TakRoutes.Route next = new TakRoutes.Route(route.uid(), route.name(), points, route.colorArgb(),
                route.strokeWeight(), route.plan());
            app.store.put(MapItem.from(TakRoutes.write(next, app.comms.identity(), Instant.now()), MapItem.Origin.MINE));
            d.dispose();
        });
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> d.dispose());
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.setBorder(javax.swing.BorderFactory.createEmptyBorder(8, 8, 8, 8));
        body.add(PaneKit.toolbar(up, down, add, remove), BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new java.awt.Dimension(420, 260));
        body.add(scroll, BorderLayout.CENTER);
        body.add(PaneKit.trailing(save, cancel), BorderLayout.SOUTH);
        d.setContentPane(body);
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    private static void move(JTable table, AbstractTableModel model, List<TakRoutes.Point> points, int step) {
        int r = table.getSelectedRow();
        int to = r + step;
        if (r < 0 || to < 0 || to >= points.size()) {
            return;
        }
        points.add(to, points.remove(r));
        model.fireTableDataChanged();
        table.setRowSelectionInterval(to, to);
    }

    /** Opens a window that guides from our position to each checkpoint in turn. */
    static void navigate(Component parent, AppContext app, MapItem item) {
        TakRoutes.Route route = TakRoutes.read(item.lastEvent()).orElse(null);
        if (route == null) {
            return;
        }
        List<TakRoutes.Point> stops = route.points().stream().filter(TakRoutes.Point::checkpoint).toList();
        List<TakRoutes.Point> legs = stops.size() >= 2 ? stops : route.points();
        int[] next = {0};
        JLabel target = new JLabel();
        target.setFont(target.getFont().deriveFont(java.awt.Font.BOLD, sa.app.ui.Theme.size(15f)));
        JLabel range = new JLabel(" ");
        range.setFont(range.getFont().deriveFont(sa.app.ui.Theme.size(15f)));
        JLabel remaining = new JLabel(" ");
        // Shows the next checkpoint and moves on once we reach it.
        Runnable update = () -> {
            GeoPoint me = app.self.position();
            if (me != null && next[0] < legs.size() - 1
                && Geodesy.inverse(me, legs.get(next[0]).at()).distanceMeters() <= ARRIVED_METERS) {
                next[0]++;
            }
            TakRoutes.Point p = legs.get(next[0]);
            target.setText("Next: " + p.name() + "  (" + (next[0] + 1) + " of " + legs.size() + ")");
            if (me == null) {
                range.setText("Your position is not known");
                remaining.setText(" ");
                return;
            }
            range.setText(ItemList.rangeBearing(Geodesy.inverse(me, p.at())));
            double rest = Geodesy.inverse(me, p.at()).distanceMeters();
            for (int i = next[0]; i < legs.size() - 1; i++) {
                rest += Geodesy.inverse(legs.get(i).at(), legs.get(i + 1).at()).distanceMeters();
            }
            remaining.setText("To the end: " + ItemList.distance(rest));
        };
        Runnable listener = () -> SwingUtilities.invokeLater(update);
        app.self.addListener(listener);
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Navigate " + route.name());
        d.setModalityType(java.awt.Dialog.ModalityType.MODELESS);
        JButton back = new JButton("Previous");
        back.addActionListener(e -> {
            next[0] = Math.max(0, next[0] - 1);
            update.run();
        });
        JButton forward = new JButton("Next");
        forward.addActionListener(e -> {
            next[0] = Math.min(legs.size() - 1, next[0] + 1);
            update.run();
        });
        JButton stop = new JButton("Stop");
        stop.addActionListener(e -> d.dispose());
        d.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                app.self.removeListener(listener);
            }
        });
        JPanel body = PaneKit.column();
        body.setBorder(javax.swing.BorderFactory.createEmptyBorder(10, 12, 10, 12));
        body.add(PaneKit.row(target));
        body.add(PaneKit.row(range));
        body.add(PaneKit.row(remaining));
        body.add(PaneKit.trailing(back, forward, stop));
        d.setContentPane(body);
        update.run();
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
        if (JOptionPane.getRootFrame() == null) {
            d.dispose();
        }
    }
}
