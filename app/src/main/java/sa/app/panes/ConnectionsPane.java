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
import javax.swing.UIManager;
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
        // Opens the mesh and direct ports in the firewall.
        stack.add(new PaneKit.Section("Firewall", PaneKit.row(PaneKit.command("Open Firewall Ports", "lock_open",
            () -> sa.app.comms.FirewallSetup.openNow(app::notify)))));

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
                JButton remove = PaneKit.command("Remove", "delete", () -> {
                    app.comms.removeServer(c.config().label());
                    if (sa.app.comms.ServerEnrollment.isEnrolled(c.config())) {
                        sa.app.comms.ServerEnrollment.forget(app.settings, c.config().label());
                    }
                    save(app);
                });
                servers.add(PaneKit.row(state, remove));
                if (c.state() != TakServerConnection.State.CONNECTED && !c.lastError().isBlank()) {
                    // Plain text that wraps, since the reason can be long and comes from the network.
                    javax.swing.JTextArea why = new javax.swing.JTextArea(c.lastError());
                    why.setEditable(false);
                    why.setLineWrap(true);
                    why.setWrapStyleWord(true);
                    why.setOpaque(false);
                    why.setForeground(Theme.palette().textDim());
                    why.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
                    why.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 6, 4, 6));
                    servers.add(why);
                }
            }
            servers.revalidate();
            servers.repaint();
        };
        app.comms.addStatusListener(refresh);
        new Timer(2000, e -> refresh.run()).start();
        refresh.run();
        return stack.scroller();
    }

    /** Saves the servers in use, without passwords. */
    static void save(AppContext app) {
        StringBuilder sb = new StringBuilder();
        for (TakServerConnection c : app.comms.servers().values()) {
            TakServerConnection.Config k = c.config();
            sb.append(String.join("\t", k.label(), k.host(), Integer.toString(k.port()), Boolean.toString(k.tls()),
                k.clientCert() == null ? "" : k.clientCert().toString(),
                k.trustStore() == null ? "" : k.trustStore().toString(), Boolean.toString(k.checkName()),
                Boolean.toString(sa.app.comms.ServerEnrollment.isEnrolled(k)))).append('\n');
        }
        app.settings.set(Settings.SERVERS, sb.toString().strip());
    }

    /** Saved servers, oldest first. */
    static java.util.List<String[]> saved(AppContext app) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (String line : app.settings.get(Settings.SERVERS, "").split("\n")) {
            String[] f = line.split("\t", -1);
            // Older entries have six or seven fields, without the name check or the enrolled flag.
            if (f.length >= 6 && f.length <= 8 && !f[1].isBlank()) {
                out.add(f);
            }
        }
        return out;
    }

    /** Reconnects saved plain TCP and enrolled servers, and fills in the form for other TLS ones. */
    public static void restore(AppContext app) {
        for (String[] f : saved(app)) {
            try {
                if (!Boolean.parseBoolean(f[3])) {
                    app.comms.addServer(new TakServerConnection.Config(f[0], f[1], Integer.parseInt(f[2]), false,
                        null, null, null, null));
                } else if (f.length == 8 && Boolean.parseBoolean(f[7])) {
                    TakServerConnection.Config c = sa.app.comms.ServerEnrollment.saved(app.settings, f[0], f[1],
                        Integer.parseInt(f[2]), Boolean.parseBoolean(f[6]));
                    if (c != null) {
                        app.comms.addServer(c);
                    } else {
                        app.notify(f[0] + ": its enrolled certificate is gone; enroll again from TAK Server");
                    }
                }
            } catch (IllegalArgumentException e) {
                // Skip a broken entry.
            }
        }
    }

    private static String describe(TakServerConnection c) {
        return switch (c.state()) {
            case CONNECTED -> "connected" + (c.usesProtobuf() ? " (TAK protocol 1)" : " (XML)");
            case CONNECTING -> "connecting";
            case WAITING_TO_RETRY -> "retrying";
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
        JCheckBox useAuth = new JCheckBox("Use Authentication");
        JTextField user = new JTextField(14);
        JPasswordField password = new JPasswordField(14);
        JCheckBox enroll = new JCheckBox("Enroll for Client Certificates");
        enroll.setToolTipText("Sign in with the user name and password to have the server issue this computer a "
            + "client certificate, as ATAK and TAKX do");
        JSpinner enrollPort = new JSpinner(new SpinnerNumberModel(8446, 1, 65535, 1));
        enrollPort.setEditor(new JSpinner.NumberEditor(enrollPort, "#"));
        JTextField cert = new JTextField(14);
        JPasswordField certPass = new JPasswordField(14);
        JTextField trust = new JTextField(14);
        JPasswordField trustPass = new JPasswordField(14);
        JCheckBox checkName = new JCheckBox("Check the certificate's name", true);
        checkName.setToolTipText("Turn off only for a server you reach by an address its certificate does not name. "
            + "It needs the server's own trust store or a confirmed fingerprint; without one the name is always checked.");
        JButton certBrowse = browse(cert);
        Runnable states = () -> {
            boolean secure = tls.isSelected();
            useAuth.setEnabled(secure);
            boolean auth = secure && useAuth.isSelected();
            user.setEnabled(auth);
            password.setEnabled(auth);
            enroll.setEnabled(auth);
            boolean enrolling = auth && enroll.isSelected();
            enrollPort.setEnabled(enrolling);
            cert.setEnabled(secure && !enrolling);
            certPass.setEnabled(secure && !enrolling);
            certBrowse.setEnabled(secure && !enrolling);
            trust.setEnabled(secure);
            trustPass.setEnabled(secure);
            checkName.setEnabled(secure);
        };
        tls.addActionListener(e -> {
            port.setValue(tls.isSelected() ? 8089 : 8087);
            states.run();
        });
        useAuth.addActionListener(e -> states.run());
        enroll.addActionListener(e -> states.run());
        // Prefill the form with a saved TLS server that is not connected.
        saved(app).stream().filter(s -> Boolean.parseBoolean(s[3])
                && !app.comms.servers().containsKey(s[0])).findFirst().ifPresent(s -> {
            name.setText(s[0]);
            host.setText(s[1]);
            port.setValue(Integer.parseInt(s[2]));
            boolean enrolled = s.length == 8 && Boolean.parseBoolean(s[7]);
            useAuth.setSelected(enrolled);
            enroll.setSelected(enrolled);
            cert.setText(enrolled ? "" : s[4]);
            trust.setText(enrolled ? "" : s[5]);
            checkName.setSelected(s.length < 7 || Boolean.parseBoolean(s[6]));
        });
        states.run();
        int r = 0;
        r = row(f, r, "Name", name);
        r = row(f, r, "Address", host);
        r = row(f, r, "Port", PaneKit.row(port, tls));
        r = row(f, r, "", useAuth);
        r = row(f, r, "User name", user);
        r = row(f, r, "Password", password);
        r = row(f, r, "", enroll);
        r = row(f, r, "Enrollment port", enrollPort);
        r = row(f, r, "Client certificate", PaneKit.row(cert, certBrowse));
        r = row(f, r, "Its password", certPass);
        r = row(f, r, "Trust store", PaneKit.row(trust, browse(trust)));
        r = row(f, r, "Its password", trustPass);
        r = row(f, r, "", checkName);
        // A wrapping status line, so a long message never squeezes the form's fields.
        javax.swing.JTextArea error = new javax.swing.JTextArea(" ", 1, 24);
        error.setEditable(false);
        error.setFocusable(false);
        error.setLineWrap(true);
        error.setWrapStyleWord(true);
        error.setOpaque(false);
        error.setBorder(null);
        error.setFont(UIManager.getFont("Label.font"));
        error.setForeground(Theme.palette().alert());
        JButton[] connect = new JButton[1];
        connect[0] = PaneKit.command("Connect", "lan", () -> {
            TakServerConnection.Config typed;
            try {
                typed = new TakServerConnection.Config(name.getText().trim(),
                    host.getText().trim().toLowerCase(Locale.ROOT), (Integer) port.getValue(), tls.isSelected(),
                    path(cert), certPass.getPassword(), path(trust), trustPass.getPassword(), checkName.isSelected());
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
                return;
            }
            if (!(tls.isSelected() && useAuth.isSelected() && enroll.isSelected())) {
                app.comms.addServer(typed);
                save(app);
                error.setText(" ");
                return;
            }
            if (user.getText().isBlank() || password.getPassword().length == 0) {
                error.setText("Enter the user name and password the server gave you");
                return;
            }
            sa.app.comms.ServerEnrollment.Request request = new sa.app.comms.ServerEnrollment.Request(typed.label(),
                typed.host(), typed.port(), (Integer) enrollPort.getValue(), user.getText().trim(),
                password.getPassword(), typed.trustStore(), typed.trustStorePassword(), null, typed.checkName());
            connect[0].setEnabled(false);
            error.setForeground(Theme.palette().text());
            error.setText("Enrolling with " + typed.host() + "...");
            enrollInBackground(app, request, connect[0], error, password);
        });
        JButton importPackage = PaneKit.command("Import Connection Package", "package_2", () -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("TAK connection packages (.zip)", "zip"));
            if (fc.showOpenDialog(f) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            java.nio.file.Path file = fc.getSelectedFile().toPath();
            error.setForeground(Theme.palette().alert());
            java.util.List<sa.net.ConnectionPackage.Server> servers;
            try {
                if (java.nio.file.Files.size(file) > sa.net.ConnectionPackage.MAX_BYTES) {
                    error.setText(file.getFileName() + " is too large to be a connection package");
                    return;
                }
                servers = sa.net.ConnectionPackage.read(java.nio.file.Files.readAllBytes(file));
            } catch (java.io.IOException ex) {
                error.setText("Could not read " + file.getFileName() + ": " + ex.getMessage());
                return;
            }
            sa.net.ConnectionPackage.Server s = servers.stream()
                .filter(x -> x.protocol().equals("ssl") || x.protocol().equals("tcp")).findFirst().orElse(null);
            if (s == null) {
                error.setText(file.getFileName() + " has no TAK server connection TAS II can use");
                return;
            }
            boolean secure = s.protocol().equals("ssl");
            name.setText(s.description());
            host.setText(s.host());
            tls.setSelected(secure);
            port.setValue(s.port());
            checkName.setSelected(false);
            cert.setText("");
            certPass.setText("");
            if (!secure) {
                useAuth.setSelected(false);
                states.run();
                error.setText("Set up " + s.description() + "; press Connect");
                return;
            }
            if (s.clientCert() == null) {
                // Packages without a certificate have the device enroll for one with its user name and password.
                try {
                    java.nio.file.Path trustCopy = null;
                    if (s.trustStore() != null) {
                        java.nio.file.Path dir = sa.app.Product.dataDir().resolve("certs");
                        java.nio.file.Files.createDirectories(dir);
                        sa.app.Product.makePrivate(dir);
                        trustCopy = dir.resolve(s.description().replaceAll("[^A-Za-z0-9._-]", "_") + "-package-trust.p12");
                        java.nio.file.Files.write(trustCopy, s.trustStore());
                    }
                    trust.setText(trustCopy == null ? "" : trustCopy.toString());
                    trustPass.setText(new String(s.trustStorePassword()));
                } catch (java.io.IOException ex) {
                    error.setText("Could not keep the package's trust store: " + ex.getMessage());
                    return;
                }
                useAuth.setSelected(true);
                enroll.setSelected(true);
                states.run();
                error.setText("Set up " + s.description() + "; enter your user name and password, then press Connect");
                return;
            }
            try {
                TakServerConnection.Config cfg = sa.app.comms.ServerEnrollment.importCertificates(app.settings,
                    s.description(), s.host().toLowerCase(Locale.ROOT), s.port(), s.clientCert(),
                    s.clientCertPassword(), s.trustStore(), s.trustStorePassword());
                app.comms.addServer(cfg);
                save(app);
                error.setForeground(Theme.palette().text());
                error.setText("Imported " + s.description() + "; connecting with its certificate");
            } catch (java.io.IOException | java.security.GeneralSecurityException ex) {
                error.setText("Could not use the certificates in " + file.getFileName() + ": " + ex.getMessage());
            }
        });
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r++;
        c.gridx = 1;
        c.anchor = GridBagConstraints.WEST;
        f.add(connect[0], c);
        c.gridy = r++;
        f.add(importPackage, c);
        c.gridy = r;
        c.gridx = 0;
        c.gridwidth = 2;
        c.fill = GridBagConstraints.HORIZONTAL;
        f.add(error, c);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.add(f, BorderLayout.NORTH);
        wrap.add(PaneKit.hint("Certificates are PKCS#12 (.p12), as TAK Server and its data packages issue them. "
            + "With enrollment, the server issues the certificate and TAS II keeps it, with its password in the "
            + "system keychain."), BorderLayout.SOUTH);
        return wrap;
    }

    // Enrolls off the event thread, asks before trusting an unknown enrollment certificate, then connects.
    private static void enrollInBackground(AppContext app, sa.app.comms.ServerEnrollment.Request request,
                                           JButton connect, javax.swing.JTextArea status, JPasswordField password) {
        Thread t = new Thread(() -> {
            sa.app.comms.ServerEnrollment.Request next = request;
            while (true) {
                try {
                    TakServerConnection.Config cfg = sa.app.comms.ServerEnrollment.enroll(app.settings, app.self.uid(),
                        next);
                    javax.swing.SwingUtilities.invokeLater(() -> {
                        app.comms.addServer(cfg);
                        save(app);
                        password.setText("");
                        status.setText("Enrolled; connecting with the new certificate");
                        connect.setEnabled(true);
                    });
                    return;
                } catch (sa.net.CertEnrollment.UntrustedServer u) {
                    String pin = askToTrust(next.host(), next.enrollPort(), u);
                    if (pin == null) {
                        finish(status, connect, "Enrollment canceled; the server's certificate was not trusted");
                        return;
                    }
                    next = new sa.app.comms.ServerEnrollment.Request(next.label(), next.host(), next.streamPort(),
                        next.enrollPort(), next.user(), next.password(), next.trustStore(), next.trustStorePassword(),
                        pin, next.checkName());
                } catch (java.io.IOException | java.security.GeneralSecurityException | RuntimeException e) {
                    org.slf4j.LoggerFactory.getLogger(ConnectionsPane.class).warn("enrollment with {} failed",
                        next.host(), e);
                    finish(status, connect, "Could not enroll: " + message(e));
                    return;
                }
            }
        }, "sa-enroll");
        t.setDaemon(true);
        t.start();
    }

    // Shows the enrollment certificate's fingerprint and returns it when the user trusts it, or null.
    private static String askToTrust(String host, int port, sa.net.CertEnrollment.UntrustedServer u) {
        String[] answer = new String[1];
        try {
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                java.security.cert.X509Certificate c = u.certificate();
                JPanel body = PaneKit.column();
                // Plain text areas, since the address and the certificate names must never render as HTML.
                javax.swing.JTextArea text = new javax.swing.JTextArea("The certificate on " + host + ":" + port
                    + " is not signed by an authority this computer trusts. Compare its fingerprint with the one your "
                    + "server administrator gives you, and only continue if they match.\n\nIssued to: "
                    + c.getSubjectX500Principal().getName() + "\nIssued by: " + c.getIssuerX500Principal().getName(),
                    6, 48);
                text.setEditable(false);
                text.setLineWrap(true);
                text.setWrapStyleWord(true);
                text.setOpaque(false);
                text.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
                body.add(text);
                // The fingerprint gets the full width in a fixed-width font, so it is easy to read and copy.
                JLabel fpHeading = new JLabel("SHA-256 fingerprint");
                fpHeading.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
                body.add(fpHeading);
                javax.swing.JTextArea fp = new javax.swing.JTextArea(u.fingerprint().replaceAll("(([0-9A-F]{2}:){16})", "$1\n"), 2, 48);
                fp.setEditable(false);
                fp.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, fp.getFont().getSize()));
                fp.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
                body.add(fp);
                int choice = javax.swing.JOptionPane.showOptionDialog(null, body, "Untrusted Server Certificate",
                    javax.swing.JOptionPane.OK_CANCEL_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE, null,
                    new Object[] {"Trust and Enroll", "Cancel"}, "Cancel");
                answer[0] = choice == 0 ? u.fingerprint() : null;
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.lang.reflect.InvocationTargetException e) {
            return null;
        }
        return answer[0];
    }

    private static void finish(javax.swing.JTextArea status, JButton connect, String text) {
        javax.swing.SwingUtilities.invokeLater(() -> {
            status.setForeground(Theme.palette().alert());
            status.setText(text);
            connect.setEnabled(true);
        });
    }

    private static String message(Exception e) {
        String m = e.getMessage();
        if (e instanceof java.net.ConnectException || e instanceof java.net.SocketTimeoutException) {
            return "the enrollment port did not answer";
        }
        if (e instanceof java.net.UnknownHostException) {
            return "no such address";
        }
        if (e instanceof javax.net.ssl.SSLHandshakeException && m != null && (m.contains("No subject alternative")
            || m.contains("No name matching"))) {
            return "the server's certificate does not name this address; connect by the name on its certificate";
        }
        return m == null ? e.getClass().getSimpleName() : m;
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
