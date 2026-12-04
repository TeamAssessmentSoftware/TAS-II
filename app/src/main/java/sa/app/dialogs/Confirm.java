package sa.app.dialogs;

import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import sa.app.globe.Symbols;
import sa.app.model.MapItem;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.core.cot.Affiliation;

/** Confirm Quit and Confirm Delete questions. */
public final class Confirm {

    private Confirm() {
    }

    /** Asks whether to quit, with Yes as the default answer. */
    public static boolean quit(Component parent) {
        Object[] options = {"Yes", "Cancel"};
        return JOptionPane.showOptionDialog(parent, "Are you sure you want to quit?", "Confirm Quit",
            JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, Icons.get("warning", 18), options, options[0]) == 0;
    }

    /** Asks whether to delete a map item, showing its symbol, with No as the default answer. */
    public static boolean delete(Component parent, MapItem item) {
        return delete(parent, name(item), new FrameIcon(item.affiliation()));
    }

    /** Asks whether to delete something by name, with No as the default answer. */
    public static boolean delete(Component parent, String name) {
        return delete(parent, name, Icons.get("delete", 28));
    }

    private static boolean delete(Component parent, String name, Icon icon) {
        JPanel body = PaneKit.column();
        body.add(new JLabel("Deleting " + name));
        body.add(javax.swing.Box.createVerticalStrut(10));
        JLabel warn = new JLabel("Warning:");
        warn.setForeground(Theme.palette().alert());
        body.add(PaneKit.row(warn, new JLabel("Are you sure you want to delete this object?")));
        Object[] options = {"Yes", "No"};
        boolean yes = JOptionPane.showOptionDialog(parent, body, "Confirm Delete - " + name,
            JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, icon, options, options[1]) == 0;
        if (yes) {
            sa.app.AppContext.SYSTEM.info("Delete", "Deleted " + name);
        }
        return yes;
    }

    private static String name(MapItem item) {
        String t = item.title();
        return t == null || t.isBlank() ? item.uid() : t;
    }

    // The item's affiliation frame, as drawn on the globe.
    private record FrameIcon(Affiliation affiliation) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setStroke(new BasicStroke(1.5f));
            Symbols.frame(g, affiliation == null ? Affiliation.UNKNOWN : affiliation, x + 16, y + 16, 26);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 32;
        }

        @Override
        public int getIconHeight() {
            return 32;
        }
    }
}
