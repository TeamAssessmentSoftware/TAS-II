package sa.app.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.globe.Symbols;
import sa.app.panes.PointDropperPane;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.core.coord.CoordParser;
import sa.core.cot.Affiliation;
import sa.core.geo.GeoPoint;

/**
 * Go To Location, as TAKX's: type a position in decimal degrees, DM, DMS, UTM or MGRS and the focused
 * globe flies there. Picking a marker in the palette also drops that kind of point at the spot.
 */
public final class GoToDialog {

    private GoToDialog() {
    }

    public static void show(Component parent, AppContext app) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Go To Location");
        d.setModalityType(java.awt.Dialog.ModalityType.MODELESS);
        JTextField field = new JTextField(30);
        field.putClientProperty("JTextField.placeholderText", "Enter Location Here");
        JLabel error = new JLabel(" ");
        error.setForeground(Theme.palette().alert());

        // the marker palette: none, then the four affiliation frames
        Affiliation[] marker = {null};
        ButtonGroup group = new ButtonGroup();
        JPanel palette = PaneKit.row();
        JToggleButton none = new JToggleButton(Icons.get("cancel", 16), true);
        none.setToolTipText("Go there without dropping a marker");
        none.addActionListener(e -> marker[0] = null);
        group.add(none);
        palette.add(none);
        for (Affiliation a : new Affiliation[] {Affiliation.UNKNOWN, Affiliation.FRIEND, Affiliation.NEUTRAL,
            Affiliation.HOSTILE}) {
            JToggleButton b = new JToggleButton(new Swatch(a));
            b.addActionListener(e -> marker[0] = a);
            group.add(b);
            palette.add(b);
        }

        Runnable go = () -> {
            try {
                GeoPoint p = CoordParser.parse(field.getText());
                GlobePane g = app.activeGlobe();
                if (g != null && g.controller() != null) {
                    g.controller().lookAt(p, Math.min(g.controller().state().height(), 64_000));
                }
                if (marker[0] != null) {
                    PointDropperPane.drop(app, marker[0], "", p);
                }
                d.dispose();
            } catch (IllegalArgumentException ex) {
                error.setText("Cannot read that position.");
            }
        };
        field.addActionListener(e -> go.run());
        JButton ok = new JButton("OK");
        ok.addActionListener(e -> go.run());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> d.dispose());

        JPanel body = new JPanel(new BorderLayout(6, 6));
        body.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        body.add(new JLabel("Location may be formatted as decimal degrees, DM, DMS, or MGRS."), BorderLayout.NORTH);
        body.add(field, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(palette, BorderLayout.WEST);
        bottom.add(PaneKit.row(error, ok, cancel), BorderLayout.EAST);
        body.add(bottom, BorderLayout.SOUTH);
        d.setContentPane(body);
        d.getRootPane().setDefaultButton(ok);
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    // small affiliation frame drawn on each palette button
    private record Swatch(Affiliation a) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Symbols.frame(g, a, x + 9, y + 8, 12);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 18;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}
