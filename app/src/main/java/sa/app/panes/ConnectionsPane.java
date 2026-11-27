package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.nio.file.Path;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.Timer;
import sa.app.AppContext;
import sa.app.Settings;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.net.MeshTransport;
import sa.net.TakServerConnection;

/** The mesh and TAK Server connections, with their live state. */
public final class ConnectionsPane {

    private ConnectionsPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();

        JPanel meshBody = PaneKit.column();
        JCheckBox mesh = new JCheckBox("Mesh SA on the local network (239.2.3.1:6969)",
            app.comms.mesh().state() == MeshTransport.State.RUNNING);
        JLabel meshState = new JLabel();
        mesh.addActionListener(e -> {
            app.comms.setMeshEnabled(mesh.isSelected());
            app.settings.set(Settings.MESH_ENABLED, Boolean.toString(mesh.isSelected()));
        });
        meshBody.add(PaneKit.row(mesh));
        meshBody.add(PaneKit.row(meshState));
        stack.add(new PaneKit.Section("Mesh", meshBody));

        JPanel servers = PaneKit.column();
        stack.add(new PaneKit.Section("TAK Servers", servers));
        stack.add(new PaneKit.Section("Add a TAK Server", serverForm(app)));

        Runnable refresh = () -> {
            MeshTransport m = app.comms.mesh();
            meshState.setText(switch (m.state()) {
                case RUNNING -> "Listening. " + m.receivedCount() + " received, " + m.rejectedCount() + " unreadable.";
                case FAILED -> "Could not start: " + m.failure();
                case STOPPED -> "Off.";
            });
            servers.removeAll();
            if (app.comms.servers().isEmpty()) {
                servers.add(PaneKit.hint("No servers yet."));
            }
            for (TakServerConnection c : app.comms.servers().values()) {
                JLabel state = new JLabel(c.config().label() + ": " + describe(c));
                state.setForeground(c.state() == TakServerConnection.State.CONNECTED
                    ? Theme.palette().ok() : Theme.palette().text());
                JButton remove = PaneKit.command("Remove", "delete", () -> app.comms.removeServer(c.config().label()));
                servers.add(PaneKit.row(state, remove));
            }
            servers.revalidate();
            servers.repaint();
        };
        app.comms.addStatusListener(refresh);
        new Timer(2000, e -> refresh.run()).start();
        refresh.run();
        return stack.scroller();
    }

    private static String describe(TakServerConnection c) {
        return switch (c.state()) {
            case CONNECTED -> "connected" + (c.usesProtobuf() ? " (TAK protocol 1)" : " (XML)");
            case CONNECTING -> "connecting";
            case WAITING_TO_RETRY -> "retrying" + (c.lastError().isBlank() ? "" : ": " + c.lastError());
            case STOPPED -> "stopped";
        };
    }

    private static JComponent serverForm(AppContext app) {
        JPanel f = new JPanel(new GridBagLayout());
        f.setOpaque(false);
        JTextField name = new JTextField(16);
        JTextField host = new JTextField(16);
        JSpinner port = new JSpinner(new SpinnerNumberModel(8089, 1, 65535, 1));
        port.setEditor(new JSpinner.NumberEditor(port, "#"));
        JCheckBox tls = new JCheckBox("TLS", true);
        JTextField cert = new JTextField(14);
        JPasswordField certPass = new JPasswordField(14);
        JTextField trust = new JTextField(14);
        JPasswordField trustPass = new JPasswordField(14);
        tls.addActionListener(e -> port.setValue(tls.isSelected() ? 8089 : 8087));
        int r = 0;
        r = row(f, r, "Name", name);
        r = row(f, r, "Address", host);
        r = row(f, r, "Port", PaneKit.row(port, tls));
        r = row(f, r, "Client certificate", PaneKit.row(cert, browse(cert)));
        r = row(f, r, "Its password", certPass);
        r = row(f, r, "Trust store", PaneKit.row(trust, browse(trust)));
        r = row(f, r, "Its password", trustPass);
        JLabel error = new JLabel(" ");
        error.setForeground(Theme.palette().alert());
        JButton connect = PaneKit.command("Connect", "lan", () -> {
            try {
                TakServerConnection.Config cfg = new TakServerConnection.Config(name.getText().trim(),
                    host.getText().trim().toLowerCase(Locale.ROOT), (Integer) port.getValue(), tls.isSelected(),
                    path(cert), certPass.getPassword(), path(trust), trustPass.getPassword());
                app.comms.addServer(cfg);
                error.setText(" ");
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
            }
        });
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r++;
        c.gridx = 1;
        c.anchor = GridBagConstraints.WEST;
        f.add(connect, c);
        c.gridy = r;
        f.add(error, c);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.add(f, BorderLayout.NORTH);
        wrap.add(PaneKit.hint("Certificates are PKCS#12 (.p12), as TAK Server and its data packages issue them."),
            BorderLayout.SOUTH);
        return wrap;
    }

    private static Path path(JTextField f) {
        String t = f.getText().trim();
        return t.isEmpty() ? null : Path.of(t);
    }

    private static JButton browse(JTextField target) {
        JButton b = new JButton("...");
        b.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            if (fc.showOpenDialog(target) == JFileChooser.APPROVE_OPTION) {
                target.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        return b;
    }

    private static int row(JPanel f, int r, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 2, 8);
        f.add(new JLabel(label), c);
        c.gridx = 1;
        f.add(field, c);
        return r + 1;
    }
}
