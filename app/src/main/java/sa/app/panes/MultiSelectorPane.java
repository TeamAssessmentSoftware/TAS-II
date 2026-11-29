package sa.app.panes;

import java.time.Instant;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.CotBuilders;

/** MultiSelector pane listing the items picked with Select and the actions that apply to all of them. */
public final class MultiSelectorPane {

    private MultiSelectorPane() {
    }

    public static JComponent create(AppContext app) {
        DefaultTableModel model = new DefaultTableModel(new String[] {"Name", "Type"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        JLabel title = new JLabel("Nothing selected. Use Home, Select to draw around items.");
        // Refills the list from the selection.
        Runnable refresh = () -> {
            model.setRowCount(0);
            List<MapItem> items = items(app);
            for (MapItem i : items) {
                model.addRow(new Object[] {i.title(), i.cotType()});
            }
            title.setText(items.isEmpty() ? "Nothing selected. Use Home, Select to draw around items."
                : items.size() + (items.size() == 1 ? " item selected" : " items selected"));
        };
        app.multi.addListener(() -> SwingUtilities.invokeLater(refresh));
        app.store.addListener((item, removed) -> {
            if (removed && item != null) {
                app.multi.remove(item.uid());
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> {
            int r = table.getSelectedRow();
            List<String> uids = app.multi.uids();
            if (!e.getValueIsAdjusting() && r >= 0 && r < uids.size()) {
                app.store.select(uids.get(r));
            }
        });

        JButton send = PaneKit.tool("share", null, "Send as CoT", () -> {
            int n = 0;
            for (MapItem i : items(app)) {
                if (i.lastEvent() != null) {
                    app.comms.publish(i.lastEvent());
                    n++;
                }
            }
            app.notify("Sent " + n + (n == 1 ? " item" : " items"));
        });
        JButton hide = PaneKit.tool("visibility_off", null, "Hide", () -> {
            items(app).forEach(i -> app.store.setHidden(i.uid(), true));
            app.notify("Hidden. Show them again from Overlays.");
        });
        JButton delete = PaneKit.tool("delete", null, "Delete", () -> {
            List<MapItem> items = items(app);
            if (items.isEmpty() || JOptionPane.showConfirmDialog(table, "Delete " + items.size()
                + (items.size() == 1 ? " item?" : " items?"), "Delete", JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) {
                return;
            }
            for (MapItem i : items) {
                app.store.remove(i.uid());
                if (i.origin() == MapItem.Origin.MINE) {
                    app.comms.publish(CotBuilders.delete(i.uid(), Instant.now()));
                }
            }
            app.multi.clear();
        });
        JButton clear = PaneKit.tool("close", null, "Clear the selection", app.multi::clear);
        refresh.run();
        return PaneKit.pane(PaneKit.toolbar(title, send, hide, delete, clear), new JScrollPane(table));
    }

    private static List<MapItem> items(AppContext app) {
        return app.multi.uids().stream().map(u -> app.store.get(u).orElse(null))
            .filter(java.util.Objects::nonNull).toList();
    }
}
