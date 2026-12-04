package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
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
import sa.app.maps.FileImport;
import sa.app.model.FileOverlays;
import sa.app.model.MapItem;
import sa.core.cot.TakRoutes;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Overlays pane with the category tree and the chosen category's items. */
public final class OverlaysPane {

    // Tree entry and its item filter, with the overlay set for an imported file.
    private record Category(String name, Predicate<MapItem> filter, FileOverlays.Overlay overlay) {
        Category(String name, Predicate<MapItem> filter) {
            this(name, filter, null);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private OverlaysPane() {
    }

    public static JComponent create(AppContext app) {
        // Imported items only list under File Overlays.
        Predicate<MapItem> live = i -> i.origin() != MapItem.Origin.FILE;
        DefaultMutableTreeNode home = new DefaultMutableTreeNode(new Category("Home", i -> true));
        DefaultMutableTreeNode alerts = new DefaultMutableTreeNode(new Category("Alerts",
            live.and(i -> i.cotType().startsWith("b-a"))));
        alerts.add(new DefaultMutableTreeNode(new Category("Data Mon", i -> false)));
        home.add(alerts);
        home.add(new DefaultMutableTreeNode(new Category("Groups", i -> false)));
        home.add(new DefaultMutableTreeNode(new Category("Team", live.and(i -> i.kind() == MapItem.Kind.CONTACT))));
        home.add(new DefaultMutableTreeNode(new Category("Annotations", live.and(i -> i.kind() == MapItem.Kind.SPOT))));
        DefaultMutableTreeNode files = new DefaultMutableTreeNode(new Category("File Overlays", live.negate()));
        home.add(files);
        home.add(new DefaultMutableTreeNode(new Category("Markers",
            live.and(i -> i.kind() == MapItem.Kind.MARKER && !i.cotType().startsWith("b-a")
                && !i.cotType().equals(TakRoutes.TYPE)))));
        home.add(new DefaultMutableTreeNode(new Category("Media", i -> false)));
        // Routes list under Navigation.
        home.add(new DefaultMutableTreeNode(new Category("Navigation", live.and(i -> i.cotType().equals(TakRoutes.TYPE)))));
        home.add(new DefaultMutableTreeNode(new Category("Shapes", live.and(i -> i.cotType().startsWith("u-d")))));
        DefaultTreeModel treeModel = new DefaultTreeModel(home);
        JTree tree = new JTree(treeModel);
        tree.setRootVisible(true);
        tree.setFont(tree.getFont().deriveFont(tree.getFont().getSize2D() * 1.1f));
        tree.setRowHeight(tree.getFontMetrics(tree.getFont()).getHeight() + 16);
        tree.setCellRenderer(new RowLines());
        tree.setBackground(Theme.palette().background());
        tree.expandRow(0);
        tree.expandRow(1);

        Items model = new Items(app);
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getColumnModel().getColumn(0).setMaxWidth(30);
        table.setFillsViewportHeight(true);
        table.setRowHeight(24);
        // True while the list rebuilds, so restoring the selection does nothing else.
        boolean[] restoring = {false};
        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            if (e.getValueIsAdjusting() || row < 0 || restoring[0]) {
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
        // Rebuilds the list on each change and keeps the selected row.
        app.store.addListener((item, removed) -> {
            int row = table.getSelectedRow();
            String keep = row >= 0 && row < model.rows.size() ? model.rows.get(row).uid() : null;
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

        // One entry per imported file under File Overlays.
        Runnable fileEntries = () -> {
            files.removeAllChildren();
            for (FileOverlays.Overlay o : app.files.all()) {
                Set<String> uids = Set.copyOf(o.uids());
                files.add(new DefaultMutableTreeNode(new Category(o.name(), i -> uids.contains(i.uid()), o)));
            }
            treeModel.nodeStructureChanged(files);
            tree.expandPath(new TreePath(files.getPath()));
            // Select File Overlays when the selected file was removed.
            if (tree.getSelectionPath() == null) {
                tree.setSelectionPath(new TreePath(files.getPath()));
            }
            model.refresh();
        };
        app.files.addListener(fileEntries);
        fileEntries.run();
        // Right-click menu for an imported file.
        tree.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mousePressed(java.awt.event.MouseEvent e) {
                popup(e);
            }

            @Override
            public void mouseReleased(java.awt.event.MouseEvent e) {
                popup(e);
            }

            private void popup(java.awt.event.MouseEvent e) {
                TreePath p = tree.getPathForLocation(e.getX(), e.getY());
                if (!e.isPopupTrigger() || p == null) {
                    return;
                }
                FileOverlays.Overlay o = ((Category) ((DefaultMutableTreeNode) p.getLastPathComponent()).getUserObject()).overlay();
                if (o == null) {
                    return;
                }
                tree.setSelectionPath(p);
                JPopupMenu menu = new JPopupMenu();
                JMenuItem go = new JMenuItem("Go To");
                go.addActionListener(a -> FileImport.goTo(app,
                    o.uids().stream().flatMap(uid -> app.store.get(uid).stream()).toList()));
                JMenuItem remove = new JMenuItem("Remove");
                remove.addActionListener(a -> {
                    if (!sa.app.dialogs.Confirm.delete(tree, o.name())) {
                        return;
                    }
                    app.store.removeAll(o.uids());
                    app.files.remove(o.id());
                });
                menu.add(go);
                menu.add(remove);
                menu.show(tree, e.getX(), e.getY());
            }
        });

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

    /** Tree rows with a divider line under each, as TAKX draws its overlay categories. */
    private static final class RowLines extends javax.swing.tree.DefaultTreeCellRenderer {
        @Override
        public java.awt.Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected,
                boolean expanded, boolean leaf, int row, boolean focus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus);
            setIcon(null);
            setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.palette().line()),
                javax.swing.BorderFactory.createEmptyBorder(0, 4, 0, 24)));
            return this;
        }
    }
}
