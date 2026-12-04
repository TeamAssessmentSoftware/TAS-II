package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.core.coord.CoordFormat;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotXml;
import sa.core.geo.Geodesy;

/** Details and raw CoT of the selected item. */
public final class PropertiesPane {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private PropertiesPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();
        JPanel grid = new JPanel(new GridBagLayout());
        grid.setOpaque(false);
        JTextArea raw = new JTextArea(10, 30);
        raw.setEditable(false);
        raw.setLineWrap(true);
        raw.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 11));
        JButton delete = PaneKit.command("Delete", "delete", () -> app.store.selected().ifPresent(item -> {
            if (!sa.app.dialogs.Confirm.delete(grid, item)) {
                return;
            }
            app.store.remove(item.uid());
            if (item.origin() == MapItem.Origin.MINE) {
                app.comms.publish(CotBuilders.delete(item.uid(), java.time.Instant.now()));
            }
        }));
        PaneKit.Section details = new PaneKit.Section("Details", grid);
        JPanel rawBody = new JPanel(new BorderLayout());
        rawBody.setOpaque(false);
        rawBody.add(new JScrollPane(raw), BorderLayout.CENTER);
        PaneKit.Section rawSection = new PaneKit.Section("CoT", rawBody);
        rawSection.setOpen(false);
        RangeFanEditor fan = new RangeFanEditor(app);
        PaneKit.Section fanSection = new PaneKit.Section("Range Fan", fan.component());
        ShapeEditor shape = new ShapeEditor(app);
        PaneKit.Section shapeSection = new PaneKit.Section("Shape", shape.component());
        stack.add(details).add(shapeSection).add(fanSection).add(rawSection);

        Runnable update = () -> {
            grid.removeAll();
            MapItem item = app.store.selected().orElse(null);
            boolean isFan = item != null && sa.core.cot.RangeFans.isFan(item.lastEvent());
            fanSection.setVisible(isFan);
            boolean isShape = ShapeEditor.handles(item);
            shapeSection.setVisible(isShape);
            if (isShape) {
                shape.show(item);
            }
            if (isFan) {
                fan.show(item);
            }
            if (item == null) {
                // Empty state.
                JLabel none = new JLabel("Nothing Selected", sa.app.ui.Icons.get("warning", 16), JLabel.LEFT);
                none.setFont(none.getFont().deriveFont(java.awt.Font.BOLD));
                grid.add(none);
                raw.setText("");
                delete.setVisible(false);
            } else {
                int r = 0;
                r = row(grid, r, "Name", item.title());
                r = row(grid, r, "Type", item.cotType());
                r = row(grid, r, "MGRS", CoordFormat.MGRS.format(item.position()));
                r = row(grid, r, "Lat/Lon", CoordFormat.DD.format(item.position()));
                if (item.position().hasHeight()) {
                    r = row(grid, r, "Height", sa.core.geo.Units.height(item.position().heightHae()) + " HAE");
                }
                if (app.self.position() != null) {
                    r = row(grid, r, "From you", ItemList.rangeBearing(app.self.position(), item.position()));
                }
                r = row(grid, r, "Source", item.origin().name().toLowerCase(Locale.ROOT));
                r = row(grid, r, "Updated", item.updated() == null ? "" : TIME.format(item.updated()));
                r = row(grid, r, "Stale", item.stale() == null ? "" : TIME.format(item.stale()));
                if (!item.remarks().isBlank()) {
                    r = row(grid, r, "Remarks", item.remarks());
                }
                GridBagConstraints c = new GridBagConstraints();
                c.gridy = r;
                c.gridx = 0;
                c.gridwidth = 2;
                c.anchor = GridBagConstraints.WEST;
                c.insets = new Insets(8, 0, 0, 0);
                grid.add(delete, c);
                delete.setVisible(true);
                raw.setText(item.lastEvent() == null ? "" : CotXml.write(item.lastEvent()));
                raw.setCaretPosition(0);
            }
            grid.revalidate();
            grid.repaint();
        };
        app.store.addListener((item, removed) -> update.run());
        update.run();
        return stack.scroller();
    }

    private static int row(JPanel grid, int r, String key, String value) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.gridx = 0;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(2, 0, 2, 10);
        JLabel k = new JLabel(key);
        k.setForeground(Theme.palette().textDim());
        grid.add(k, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        grid.add(sa.app.ui.PlainLabelUI.html("<html>" + escape(value) + "</html>"), c);
        return r + 1;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
