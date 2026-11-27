package sa.app.panes;

import java.awt.Color;
import java.awt.Font;
import java.time.Instant;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.Timer;
import sa.app.AppContext;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.core.cot.CotBuilders;
import sa.core.geo.GeoPoint;

/**
 * The ALERT pane: TAKX's emergency beacon. Both switches must be unlocked to send, so one stray click
 * cannot raise an emergency. While armed it resends every 10 seconds; locking either switch sends
 * the cancel that clears the alert on every other client.
 */
public final class AlertPane {

    private static final int RESEND_MS = 10_000;

    private AlertPane() {
    }

    public static JComponent create(AppContext app) {
        JToggleButton first = new JToggleButton("Off");
        JToggleButton second = new JToggleButton("Off");
        JLabel firstState = new JLabel("LOCKED");
        JLabel secondState = new JLabel("LOCKED");
        JComboBox<CotBuilders.Emergency> type = new JComboBox<>(CotBuilders.Emergency.values());
        JTextField message = new JTextField(20);
        JLabel status = new JLabel(" ");
        boolean[] armed = {false};

        // resends the beacon while both switches are on, so others keep seeing it until it is cancelled
        Timer resend = new Timer(RESEND_MS, e -> send(app, (CotBuilders.Emergency) type.getSelectedItem(),
            message.getText(), status));

        Runnable update = () -> {
            style(first, firstState);
            style(second, secondState);
            boolean now = first.isSelected() && second.isSelected();
            if (now == armed[0]) {
                return;
            }
            GeoPoint me = app.self.position();
            if (now && me == null) {
                status.setText("Set your location first: no position to send.");
                status.setForeground(Theme.palette().alert());
                second.setSelected(false);
                style(second, secondState);
                return;
            }
            armed[0] = now;
            if (now) {
                send(app, (CotBuilders.Emergency) type.getSelectedItem(), message.getText(), status);
                resend.start();
            } else {
                resend.stop();
                GeoPoint p = me != null ? me : GeoPoint.of(0, 0);
                app.comms.publish(CotBuilders.emergencyCancel(app.comms.identity(), p.latitude(), p.longitude(),
                    Instant.now()));
                status.setText("Emergency cancelled.");
                status.setForeground(Theme.palette().text());
            }
        };
        first.addActionListener(e -> update.run());
        second.addActionListener(e -> update.run());

        JPanel body = PaneKit.column();
        body.add(PaneKit.row(new JLabel("Lock both switches to initiate emergency beacon")));
        body.add(PaneKit.row(first, firstState));
        body.add(PaneKit.row(second, secondState));
        body.add(PaneKit.row(new JLabel("Select the type of emergency")));
        body.add(PaneKit.row(type));
        body.add(PaneKit.row(new JLabel("Add an optional message")));
        body.add(PaneKit.row(message));
        body.add(PaneKit.row(status));
        return PaneKit.pane(null, body);
    }

    private static void send(AppContext app, CotBuilders.Emergency type, String message, JLabel status) {
        GeoPoint me = app.self.position();
        if (me == null) {
            return;
        }
        app.comms.publish(CotBuilders.emergency(app.comms.identity(), type, message, me.latitude(), me.longitude(),
            Instant.now()));
        status.setText("EMERGENCY ACTIVE: " + type.label() + " sent.");
        status.setForeground(Theme.palette().alert());
    }

    // switch look: grey "Off / LOCKED" when safe, red "On / ARMED" when unlocked
    private static void style(JToggleButton b, JLabel state) {
        boolean on = b.isSelected();
        b.setText(on ? "On" : "Off");
        state.setText(on ? "ARMED" : "LOCKED");
        state.setForeground(on ? Theme.palette().alert() : Theme.palette().text());
        state.setFont(state.getFont().deriveFont(on ? Font.BOLD : Font.PLAIN));
        b.setBackground(on ? new Color(0x8B1A1A) : null);
    }
}
