package sa.app.panes;

import java.awt.BorderLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.gps.GpsService;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;

/** Devices pane showing the position receiver with its live status and setup. */
public final class DevicesPane {

    private DevicesPane() {
    }

    public static JComponent create(AppContext app) {
        JComboBox<String> show = new JComboBox<>(new String[] {"All Devices", "GPS"});
        JLabel gps = new JLabel("", Icons.get("satellite_alt", 32), JLabel.LEFT);
        JLabel status = PaneKit.hint(" ");
        // Shows the receiver's source and what it last reported.
        Runnable refresh = () -> {
            GpsService.Kind kind = GpsService.Kind.of(app.settings.get(GpsService.SOURCE, GpsService.Kind.AUTO.name()));
            gps.setText("GPS: " + kind);
            status.setText(app.gps.status());
        };
        app.gps.addListener(() -> SwingUtilities.invokeLater(refresh));
        JButton configure = PaneKit.command("Configure", "settings", () -> setUp(app, show));
        JPanel list = PaneKit.column();
        list.add(PaneKit.row(gps));
        list.add(status);
        list.add(PaneKit.trailing(configure));
        JButton add = PaneKit.tool("add", null, "Add a device", () -> {
            Object kind = JOptionPane.showInputDialog(show, "Device type", "Add Device", JOptionPane.PLAIN_MESSAGE,
                null, new String[] {"GPS receiver"}, "GPS receiver");
            if (kind != null) {
                setUp(app, show);
            }
        });
        JPanel top = PaneKit.column();
        top.add(PaneKit.stretch(new JLabel("Show:"), new JComponent[] {show}, add));
        refresh.run();
        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        holder.add(list, BorderLayout.NORTH);
        return PaneKit.pane(top, holder);
    }

    // Opens the GPS setup in a dialog.
    private static void setUp(AppContext app, JComponent parent) {
        JScrollPane page = new JScrollPane(SettingsPane.gpsPreferences(app));
        page.setPreferredSize(new java.awt.Dimension(520, 420));
        page.setBorder(null);
        JOptionPane.showMessageDialog(parent, page, "GPS Receiver", JOptionPane.PLAIN_MESSAGE);
    }
}
