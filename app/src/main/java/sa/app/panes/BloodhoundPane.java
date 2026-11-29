package sa.app.panes;

import java.util.List;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.model.Drawings;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Bloodhound pane that follows range and bearing between two items or from our own position. */
public final class BloodhoundPane {

    private BloodhoundPane() {
    }

    public static JComponent create(AppContext app) {
        JComboBox<Choice> from = new JComboBox<>();
        JComboBox<Choice> to = new JComboBox<>();
        JCheckBox fromSelf = new JCheckBox("Navigate from self", true);
        fromSelf.setOpaque(false);
        JLabel status = new JLabel("Bloodhound is off.");
        JLabel range = new JLabel(" ");
        range.setFont(range.getFont().deriveFont(java.awt.Font.BOLD, sa.app.ui.Theme.size(16f)));

        // Refills the item lists, keeping the current picks.
        Runnable reload = () -> {
            Choice f = (Choice) from.getSelectedItem();
            Choice t = (Choice) to.getSelectedItem();
            from.removeAllItems();
            to.removeAllItems();
            for (MapItem i : app.store.all()) {
                if (i.shape().isEmpty()) {
                    from.addItem(new Choice(i.uid(), i.title()));
                    to.addItem(new Choice(i.uid(), i.title()));
                }
            }
            select(from, f);
            select(to, t);
        };
        // Shows the live range and bearing of the running Bloodhound.
        Runnable show = () -> {
            Drawings.Bloodhound b = app.drawings.bloodhound().orElse(null);
            if (b == null) {
                status.setText("Bloodhound is off.");
                range.setText(" ");
                return;
            }
            GeoPoint a = b.fromUid() == null ? app.self.position()
                : app.store.get(b.fromUid()).map(MapItem::position).orElse(null);
            GeoPoint z = app.store.get(b.toUid()).map(MapItem::position).orElse(null);
            String fromName = b.fromUid() == null ? "your position"
                : app.store.get(b.fromUid()).map(MapItem::title).orElse(b.fromUid());
            String toName = app.store.get(b.toUid()).map(MapItem::title).orElse(b.toUid());
            status.setText("From " + fromName + " to " + toName);
            range.setText(a == null || z == null ? "Waiting for positions" : ItemList.rangeBearing(Geodesy.inverse(a, z)));
        };
        fromSelf.addActionListener(e -> from.setEnabled(!fromSelf.isSelected()));
        from.setEnabled(false);

        JButton start = PaneKit.command("Start", "pets", () -> {
            Choice t = (Choice) to.getSelectedItem();
            Choice f = fromSelf.isSelected() ? null : (Choice) from.getSelectedItem();
            if (t == null) {
                app.notify("Pick an item to track");
            } else if (fromSelf.isSelected() && app.self.position() == null) {
                app.notify("Your position is not known yet. Set it or pick an item to track from.");
            } else if (f != null && f.uid.equals(t.uid)) {
                app.notify("Bloodhound needs two different items");
            } else {
                app.drawings.setBloodhound(new Drawings.Bloodhound(f == null ? null : f.uid, t.uid));
            }
        });
        JButton pick = PaneKit.command("Pick on Map", "ads_click", () -> {
            if (app.activeGlobe() != null) {
                app.activeGlobe().armPickItem("Click the item to track. Esc to cancel.", i -> {
                    select(to, new Choice(i.uid(), i.title()));
                    start.doClick();
                });
            }
        });
        JButton stop = PaneKit.command("Stop", "stop", () -> app.drawings.setBloodhound(null));

        app.store.addListener((item, removed) -> SwingUtilities.invokeLater(() -> {
            if (item == null || removed || item.shape().isEmpty()) {
                reload.run();
            }
            show.run();
        }));
        app.drawings.addListener(() -> SwingUtilities.invokeLater(show));
        app.self.addListener(() -> SwingUtilities.invokeLater(show));
        reload.run();
        show.run();

        JPanel body = PaneKit.column();
        body.add(PaneKit.stretch(new JLabel("Track"), new JComponent[] {to}));
        body.add(PaneKit.row(fromSelf));
        body.add(PaneKit.stretch(new JLabel("From"), new JComponent[] {from}));
        body.add(PaneKit.trailing(pick, start, stop));
        body.add(PaneKit.row(status));
        body.add(PaneKit.row(range));
        return PaneKit.pane(null, body);
    }

    private static void select(JComboBox<Choice> box, Choice c) {
        if (c == null) {
            return;
        }
        for (int i = 0; i < box.getItemCount(); i++) {
            if (box.getItemAt(i).uid.equals(c.uid)) {
                box.setSelectedIndex(i);
                return;
            }
        }
    }

    // One item in a list, shown by name.
    private record Choice(String uid, String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    @SuppressWarnings("unused")
    private static List<String> unused() {
        return List.of();
    }
}
