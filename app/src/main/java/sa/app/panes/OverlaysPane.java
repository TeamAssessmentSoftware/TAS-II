package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/**
 * Overlays: TAKX's category tree on the left (Home, Alerts, Groups, Team, Annotations, File
 * Overlays, Markers, Media, Navigation, Shapes) and the items of the chosen category on the right,
 * each with a box that shows or hides it on every globe.
 */
public final class OverlaysPane {

    private record Category(String name, Predicate<MapItem> filter) {
        @Override
        public String toString() {
            return name;
        }
    }

    private OverlaysPane() {
    }

    public static JComponent create(AppContext app) {
        DefaultMutableTreeNode home = new DefaultMutableTreeNode(new Category("Home", i -> true));
        DefaultMutableTreeNode alerts = new DefaultMutableTreeNode(new Category("Alerts", i -> i.cotType().startsWith("b-a")));
        alerts.add(new DefaultMutableTreeNode(new Category("Data Mon", i -> false)));
        home.add(alerts);
        home.add(new DefaultMutableTreeNode(new Category("Groups", i -> false)));
        home.add(new DefaultMutableTreeNode(new Category("Team", i -> i.kind() == MapItem.Kind.CONTACT)));
        home.add(new DefaultMutableTreeNode(new Category("Annotations", i -> i.kind() == MapItem.Kind.SPOT)));
        home.add(new DefaultMutableTreeNode(new Category("File Overlays", i -> false)));
        home.add(new DefaultMutableTreeNode(new Category("Markers",
            i -> i.kind() == MapItem.Kind.MARKER && !i.cotType().startsWith("b-a"))));
        home.add(new DefaultMutableTreeNode(new Category("Media", i -> false)));
        home.add(new DefaultMutableTreeNode(new Category("Navigation", i -> false)));
        home.add(new DefaultMutableTreeNode(new Category("Shapes", i -> i.cotType().startsWith("u-d"))));
        JTree tree = new JTree(new DefaultTreeModel(home));
        tree.setRootVisible(true);
        tree.setRowHeight(30);
        tree.setBackground(Theme.palette().background());
        tree.expandRow(0);
        tree.expandRow(1);

        Items model = new Items(app);
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setMaxWidth(30);
        table.setFillsViewportHeight(true);
        table.setRowHeight(24);
        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            if (e.getValueIsAdjusting() || row < 0) {
                return;
            }
            MapItem item = model.rows.get(row);
            app.store.select(item.uid());
            GlobePane g = app.activeGlobe();
            if (g != null && g.controller() != null) {
                g.controller().lookAt(item.position(), Math.min(g.controller().state().height(), 20_000));
            }
        });

        tree.addTreeSelectionListener(e -> {
            TreePath p = e.getNewLeadSelectionPath();
            if (p != null) {
                model.show((Category) ((DefaultMutableTreeNode) p.getLastPathComponent()).getUserObject());
            }
        });
        tree.setSelectionRow(0);
        app.store.addListener((item, removed) -> model.refresh());

        JScrollPane left = new JScrollPane(tree);
        left.setPreferredSize(new Dimension(170, 200));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, new JScrollPane(table));
        split.setResizeWeight(0.45);
        split.setBorder(null);
        return PaneKit.pane(null, split);
    }

    private static final class Items extends AbstractTableModel {
        private final AppContext app;
        private final List<MapItem> rows = new ArrayList<>();
        private Category category = new Category("Home", i -> true);

        Items(AppContext app) {
            this.app = app;
            refresh();
        }

        void show(Category c) {
            category = c;
            refresh();
        }

        void refresh() {
            rows.clear();
            app.store.all().stream().filter(category.filter()).forEach(rows::add);
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int c) {
            return c == 0 ? "" : "Name";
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
            return c == 0 ? !app.store.isHidden(i.uid()) : i.title();
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            if (c == 0) {
                app.store.setHidden(rows.get(r).uid(), !(Boolean) v);
            }
        }
    }
}
