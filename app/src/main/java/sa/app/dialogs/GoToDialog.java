package sa.app.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.core.coord.CoordParser;
import sa.core.geo.GeoPoint;

/** Go To Location: any of MGRS, UTM, DD, DMS or DDM, flown to on the active globe. */
public final class GoToDialog {

    private GoToDialog() {
    }

    public static void show(Component parent, AppContext app) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Go To Location");
        d.setModalityType(java.awt.Dialog.ModalityType.MODELESS);
        JTextField field = new JTextField(28);
        JLabel error = new JLabel(" ");
        error.setForeground(Theme.palette().alert());
        Runnable go = () -> {
            try {
                GeoPoint p = CoordParser.parse(field.getText());
                GlobePane g = app.activeGlobe();
                if (g != null && g.controller() != null) {
                    g.controller().lookAt(p, Math.min(g.controller().state().height(), 15_000));
                }
                d.dispose();
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
            }
        };
        field.addActionListener(e -> go.run());
        JButton ok = PaneKit.command("Go", "near_me", go);
        JPanel body = new JPanel(new BorderLayout(6, 6));
        body.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        body.add(PaneKit.hint("MGRS (18S UJ 23478 06483), UTM (18N 323478 4306483), or latitude and longitude "
            + "in degrees, DMS or DDM."), BorderLayout.NORTH);
        body.add(field, BorderLayout.CENTER);
        body.add(PaneKit.row(ok, error), BorderLayout.SOUTH);
        d.setContentPane(body);
        d.getRootPane().setDefaultButton(ok);
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }
}
