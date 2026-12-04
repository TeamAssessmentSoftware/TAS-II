package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import sa.app.AppContext;
import sa.app.Settings;
import sa.app.model.ContactGroups;
import sa.app.model.MapItem;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Contacts pane with our callsign and every TAK user grouped by team. */
public final class ContactsPane {

    private ContactsPane() {
    }

    public static JComponent create(AppContext app) {
        JLabel me = new JLabel(app.self.callsign(), Icons.get("person", 18), JLabel.LEFT);
        me.setFont(me.getFont().deriveFont(Font.BOLD, Theme.size(13f)));
        app.self.addListener(() -> javax.swing.SwingUtilities.invokeLater(() -> me.setText(app.self.callsign())));

        DefaultMutableTreeNode root = new DefaultMutableTreeNode("Contacts");
        DefaultTreeModel model = new DefaultTreeModel(root);
        JTree tree = new JTree(model);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setRowHeight(24);
        tree.setBackground(Theme.palette().background());

        // Rebuilds the tree grouped by team.
        Runnable rebuild = () -> {
            root.removeAllChildren();
            DefaultMutableTreeNode rooms = new DefaultMutableTreeNode("All Chat Rooms");
            DefaultMutableTreeNode groups = new DefaultMutableTreeNode("Groups");
            for (ContactGroups.Group g : groups(app)) {
                DefaultMutableTreeNode node = new DefaultMutableTreeNode(new GroupEntry(g));
                for (String uid : g.members()) {
                    node.add(new DefaultMutableTreeNode(app.store.get(uid).map(i -> (Object) new Entry(i)).orElse(uid)));
                }
                groups.add(node);
            }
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

        JButton remove = PaneKit.tool("remove", null, "Remove group", () -> {
            if (tree.getLastSelectedPathComponent() instanceof DefaultMutableTreeNode n
                && n.getUserObject() instanceof GroupEntry g
                && JOptionPane.showConfirmDialog(tree, "Remove the group " + g.group.name() + "?", "Remove group",
                    JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                List<ContactGroups.Group> all = new ArrayList<>(groups(app));
                all.removeIf(x -> x.name().equals(g.group.name()));
                app.settings.set(Settings.CONTACT_GROUPS, ContactGroups.format(all));
                rebuild.run();
            }
        });
        remove.setEnabled(false);
        tree.addTreeSelectionListener(e -> remove.setEnabled(e.getPath().getLastPathComponent()
            instanceof DefaultMutableTreeNode n && n.getUserObject() instanceof GroupEntry));
        JButton add = PaneKit.tool("add", null, "Add group", () -> {
            if (addGroup(tree, app)) {
                rebuild.run();
            }
        });

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.add(me, BorderLayout.WEST);
        top.add(PaneKit.toolbar(add, remove), BorderLayout.EAST);
        return PaneKit.pane(top, new javax.swing.JScrollPane(tree));
    }

    private static List<ContactGroups.Group> groups(AppContext app) {
        return ContactGroups.parse(app.settings.get(Settings.CONTACT_GROUPS, ""));
    }

    // Asks for a group name and members and saves the group.
    private static boolean addGroup(JComponent parent, AppContext app) {
        List<MapItem> contacts = app.store.ofKind(MapItem.Kind.CONTACT);
        JTextField name = new JTextField(18);
        PaneKit.focusWhenShown(name);
        JPanel members = new JPanel(new java.awt.GridLayout(0, 1));
        List<JCheckBox> boxes = new ArrayList<>();
        for (MapItem c : contacts) {
            JCheckBox b = new JCheckBox(c.title());
            boxes.add(b);
            members.add(b);
        }
        if (contacts.isEmpty()) {
            members.add(new JLabel("No contacts heard yet."));
        }
        JPanel form = new JPanel(new BorderLayout(0, 6));
        form.add(PaneKit.stretch(new JLabel("Group name"), new JComponent[] {name}), BorderLayout.NORTH);
        javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(members);
        scroll.setPreferredSize(new java.awt.Dimension(260, 160));
        form.add(scroll, BorderLayout.CENTER);
        while (JOptionPane.showConfirmDialog(parent, form, "Add group", JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            List<String> uids = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).isSelected()) {
                    uids.add(contacts.get(i).uid());
                }
            }
            ContactGroups.Group g = new ContactGroups.Group(name.getText(), uids);
            List<ContactGroups.Group> all = new ArrayList<>(groups(app));
            if (g.name().isEmpty()) {
                JOptionPane.showMessageDialog(parent, "Enter a group name.", "Add group", JOptionPane.WARNING_MESSAGE);
            } else if (all.stream().anyMatch(x -> x.name().equals(g.name()))) {
                JOptionPane.showMessageDialog(parent, "A group named " + g.name() + " already exists.", "Add group",
                    JOptionPane.WARNING_MESSAGE);
            } else {
                all.add(g);
                app.settings.set(Settings.CONTACT_GROUPS, ContactGroups.format(all));
                return true;
            }
        }
        return false;
    }

    // Tree node for one custom group.
    private record GroupEntry(ContactGroups.Group group) {
        @Override
        public String toString() {
            return group.name() + " (" + group.members().size() + ")";
        }
    }

    // Tree leaf for one contact.
    private record Entry(MapItem item) {
        @Override
        public String toString() {
            return item.title();
        }
    }
}
