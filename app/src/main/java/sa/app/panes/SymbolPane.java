package sa.app.panes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTree;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.Affiliation;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.SymbolCatalog;

/** 2525 pane for browsing symbols, setting amplifiers and dropping points of that type. */
public final class SymbolPane {

    private static final List<SymbolCatalog.Node> CATALOG = SymbolCatalog.load();
    private static final String[] DIMENSIONS = {"Any", "Air", "Ground", "Sea Surface", "Subsurface", "Space", "SOF"};
    private static final String[] DIMENSION_CODES = {"", "A", "G", "S", "U", "P", "F"};

    private SymbolPane() {
    }

    public static JComponent create(AppContext app) {
        DefaultMutableTreeNode root = new DefaultMutableTreeNode("2525");
        DefaultTreeModel model = new DefaultTreeModel(root);
        JTree tree = new JTree(model);
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        JTextField search = new JTextField(8);
        search.putClientProperty("JTextField.placeholderText", "Search");
        JComboBox<String> shape = new JComboBox<>(DIMENSIONS);
        JComboBox<String> affiliation = new JComboBox<>(AFFILIATIONS);
        affiliation.setSelectedIndex((int) Math.min(3, Math.max(0, app.settings.getLong(sa.app.Settings.SYMBOL_AFFILIATION, 0))));
        JTextField designation = new JTextField(10);
        designation.putClientProperty("JTextField.placeholderText", "Unique Designation");
        JTextField higher = new JTextField(10);
        higher.putClientProperty("JTextField.placeholderText", "Higher Formation");
        JTextField comments = new JTextField(10);
        comments.putClientProperty("JTextField.placeholderText", "Staff Comments");
        JLabel picked = PaneKit.hint("Pick a symbol, then Drop on Map.");

        // Shows the full tree, or a flat list of matches while searching or filtering.
        Runnable fill = () -> {
            root.removeAllChildren();
            String code = DIMENSION_CODES[shape.getSelectedIndex()];
            if (search.getText().isBlank() && code.isEmpty()) {
                CATALOG.forEach(n -> root.add(node(n)));
            } else {
                SymbolCatalog.search(CATALOG, search.getText(), code).forEach(n -> root.add(new DefaultMutableTreeNode(n)));
            }
            model.reload();
            if (root.getChildCount() < 40) {
                for (int i = 0; i < tree.getRowCount(); i++) {
                    tree.expandRow(i);
                }
            }
        };
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                fill.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                fill.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                fill.run();
            }
        });
        shape.addActionListener(e -> fill.run());
        tree.addTreeSelectionListener(e -> symbol(tree).ifPresent(n -> picked.setText(n.label() + "  " + n.cotType(
            affiliationOf(affiliation)))));
        JButton drop = PaneKit.command("Drop on Map", "add_location", () -> symbol(tree).ifPresentOrElse(n -> {
            if (app.activeGlobe() == null) {
                return;
            }
            app.activeGlobe().armPick("Click where the " + n.label() + " goes. Esc to stop.", p -> {
                String title = designation.getText().isBlank() ? n.label() : designation.getText().strip();
                String remarks = String.join("  ", higher.getText().isBlank() ? "" : "Higher Formation: "
                    + higher.getText().strip(), comments.getText().strip()).strip();
                CotEvent e = CotBuilders.marker(UUID.randomUUID().toString(), n.cotType(affiliationOf(affiliation)),
                    title, p.latitude(), p.longitude(), remarks, app.comms.identity(), Instant.now());
                app.store.put(MapItem.from(e, MapItem.Origin.MINE));
            });
        }, () -> picked.setText("Pick a symbol in the list first.")));
        fill.run();

        JPanel top = PaneKit.column();
        top.add(PaneKit.stretch(new JLabel("Search"), new JComponent[] {search}));
        top.add(PaneKit.stretch(new JLabel("Shape Filter"), new JComponent[] {shape}));
        JPanel bottom = PaneKit.column();
        bottom.add(PaneKit.stretch(new JLabel("Affiliation"), new JComponent[] {affiliation}));
        bottom.add(PaneKit.stretch(new JComponent[] {designation}));
        bottom.add(PaneKit.stretch(new JComponent[] {higher}));
        bottom.add(PaneKit.stretch(new JComponent[] {comments}));
        bottom.add(picked);
        bottom.add(PaneKit.trailing(drop));
        JPanel center = new JPanel(new java.awt.BorderLayout());
        center.setOpaque(false);
        center.add(new JScrollPane(tree), java.awt.BorderLayout.CENTER);
        center.add(bottom, java.awt.BorderLayout.SOUTH);
        return PaneKit.pane(top, center);
    }

    private static DefaultMutableTreeNode node(SymbolCatalog.Node n) {
        DefaultMutableTreeNode t = new DefaultMutableTreeNode(n);
        n.children().forEach(c -> t.add(node(c)));
        return t;
    }

    private static java.util.Optional<SymbolCatalog.Node> symbol(JTree tree) {
        Object o = tree.getLastSelectedPathComponent();
        return o instanceof DefaultMutableTreeNode t && t.getUserObject() instanceof SymbolCatalog.Node n
            && !n.code().isEmpty() ? java.util.Optional.of(n) : java.util.Optional.empty();
    }

    /** Affiliations offered for new 2525 points, in menu order. */
    public static final String[] AFFILIATIONS = {"Friend", "Hostile", "Neutral", "Unknown"};

    private static Affiliation affiliationOf(JComboBox<String> box) {
        return switch (box.getSelectedIndex()) {
            case 1 -> Affiliation.HOSTILE;
            case 2 -> Affiliation.NEUTRAL;
            case 3 -> Affiliation.UNKNOWN;
            default -> Affiliation.FRIEND;
        };
    }
}
