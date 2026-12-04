package sa.app.panes;

import java.awt.BorderLayout;
import java.util.List;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.model.Tracks;
import sa.app.ui.PaneKit;

/** Tracks pane listing breadcrumb trails with search, new track, stop and clear. */
public final class TracksPane {

    private TracksPane() {
    }

    public static JComponent create(AppContext app) {
        Tracks tracks = app.drawings.tracks;
        DefaultTableModel model = new DefaultTableModel(new String[] {"Name", "Points", "Length", "State"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        JTextField search = new JTextField(10);
        search.putClientProperty("JTextField.placeholderText", "Track Search");
        JLabel count = new JLabel("0 tracks");
        java.util.concurrent.atomic.AtomicReference<List<Tracks.Track>> shown =
            new java.util.concurrent.atomic.AtomicReference<>(List.of());

        // Refills the table with trails whose names match the search.
        Runnable refresh = () -> {
            String q = search.getText().trim().toLowerCase(Locale.ROOT);
            List<Tracks.Track> rows = tracks.all().stream()
                .filter(t -> q.isEmpty() || t.name().toLowerCase(Locale.ROOT).contains(q)).toList();
            shown.set(rows);
            int keep = table.getSelectedRow();
            model.setRowCount(0);
            for (Tracks.Track t : rows) {
                model.addRow(new Object[] {t.name(), t.fixes().size(), ItemList.distance(t.lengthMeters()),
                    t.recording() ? "Recording" : "Stopped"});
            }
            if (keep >= 0 && keep < rows.size()) {
                table.setRowSelectionInterval(keep, keep);
            }
            count.setText(tracks.all().size() + (tracks.all().size() == 1 ? " track" : " tracks"));
        };
        tracks.addListener(() -> SwingUtilities.invokeLater(refresh));
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refresh.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refresh.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refresh.run();
            }
        });

        JButton newTrack = PaneKit.tool("add", null, "New Track", () -> newTrack(table, app));
        JButton stop = PaneKit.tool("stop", null, "Start or stop recording the selected track", () -> {
            int r = table.getSelectedRow();
            if (r >= 0 && r < shown.get().size()) {
                Tracks.Track t = shown.get().get(r);
                if (t.recording()) {
                    tracks.stop(t.uid());
                } else {
                    tracks.start(t.uid(), t.name());
                }
            }
        });
        JButton remove = PaneKit.tool("remove", null, "Remove the selected track", () -> {
            int r = table.getSelectedRow();
            if (r >= 0 && r < shown.get().size()) {
                tracks.remove(shown.get().get(r).uid());
            }
        });
        JButton clear = PaneKit.tool("delete", null, "Clear Tracks", () -> {
            if (JOptionPane.showConfirmDialog(table, "Remove every track?", "Clear Tracks",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                tracks.clear();
            }
        });
        JPanel top = new JPanel(new BorderLayout(4, 0));
        top.setOpaque(false);
        top.add(search, BorderLayout.CENTER);
        top.add(PaneKit.toolbar(newTrack, stop, remove, clear), BorderLayout.EAST);
        JPanel head = PaneKit.column();
        head.add(top);
        head.add(PaneKit.row(count));
        refresh.run();
        return PaneKit.pane(head, new JScrollPane(table));
    }

    // Asks which item to track, with our own marker first.
    private static void newTrack(JComponent parent, AppContext app) {
        List<MapItem> items = app.store.all().stream().filter(i -> i.shape().isEmpty()).toList();
        String[] names = new String[items.size() + 1];
        names[0] = "Self Location Marker (" + app.self.callsign() + ")";
        for (int i = 0; i < items.size(); i++) {
            names[i + 1] = items.get(i).title();
        }
        JComboBox<String> pick = new JComboBox<>(names);
        if (JOptionPane.showConfirmDialog(parent, pick, "New Track", JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        int i = pick.getSelectedIndex();
        if (i == 0) {
            app.drawings.tracks.start(app.self.uid(), app.self.callsign());
            app.drawings.tracks.record(app.self.uid(), app.self.position(), java.time.Instant.now());
        } else if (i > 0) {
            MapItem item = items.get(i - 1);
            app.drawings.tracks.start(item.uid(), item.title());
            app.drawings.tracks.record(item.uid(), item.position(), java.time.Instant.now());
        }
    }
}
