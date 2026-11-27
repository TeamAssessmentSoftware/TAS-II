package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Font;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/**
 * The Contacts pane: our own callsign on top, then TAKX's tree of All Chat Rooms, Groups and Teams,
 * with every TAK user heard on the mesh or a server filed under their team colour. Selecting a
 * contact selects it on the globes.
 */
public final class ContactsPane {

    private ContactsPane() {
    }

    public static JComponent create(AppContext app) {
        JLabel me = new JLabel(app.self.callsign(), Icons.get("person", 18), JLabel.LEFT);
        me.setFont(me.getFont().deriveFont(Font.BOLD, 13f));
        app.self.addListener(() -> javax.swing.SwingUtilities.invokeLater(() -> me.setText(app.self.callsign())));

        DefaultMutableTreeNode root = new DefaultMutableTreeNode("Contacts");
        DefaultTreeModel model = new DefaultTreeModel(root);
        JTree tree = new JTree(model);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setRowHeight(24);
        tree.setBackground(Theme.palette().background());

        // rebuilds the tree from the store, grouping contacts by the team they report
        Runnable rebuild = () -> {
            root.removeAllChildren();
            DefaultMutableTreeNode rooms = new DefaultMutableTreeNode("All Chat Rooms");
            DefaultMutableTreeNode groups = new DefaultMutableTreeNode("Groups");
            DefaultMutableTreeNode teams = new DefaultMutableTreeNode("Teams");
            java.util.Map<String, DefaultMutableTreeNode> byTeam = new java.util.TreeMap<>();
            for (MapItem c : app.store.ofKind(MapItem.Kind.CONTACT)) {
                String team = c.lastEvent() == null ? "Unknown"
                    : c.lastEvent().detailChild("__group").map(g -> g.attr("name")).orElse("Unknown");
                byTeam.computeIfAbsent(team, DefaultMutableTreeNode::new).add(new DefaultMutableTreeNode(new Entry(c)));
            }
            byTeam.values().forEach(teams::add);
            root.add(rooms);
            root.add(groups);
            root.add(teams);
            model.reload();
            for (int i = 0; i < tree.getRowCount(); i++) {
                tree.expandRow(i);
            }
        };
        tree.addTreeSelectionListener(e -> {
            Object node = e.getPath().getLastPathComponent();
            if (node instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof Entry entry) {
                app.store.select(entry.item.uid());
            }
        });
        app.store.addListener((item, removed) -> {
            if (item == null || item.kind() == MapItem.Kind.CONTACT) {
                rebuild.run();
            }
        });
        rebuild.run();

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(me, BorderLayout.WEST);
        top.add(PaneKit.toolbar(PaneKit.tool("groups", null, "New group", null),
            PaneKit.tool("forum", null, "New chat room", null)), BorderLayout.EAST);
        return PaneKit.pane(top, new javax.swing.JScrollPane(tree));
    }

    // tree leaf for one contact, showing its callsign
    private record Entry(MapItem item) {
        @Override
        public String toString() {
            return item.title();
        }
    }
}
