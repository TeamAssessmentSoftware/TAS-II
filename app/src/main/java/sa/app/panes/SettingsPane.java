package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import sa.app.AppContext;
import sa.app.Settings;
import sa.app.gps.GpsService;
import sa.app.model.Self;
import sa.app.ui.Icons;
import sa.app.ui.Palette;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Settings pane with a list of preference pages. */
public final class SettingsPane {

    private record Page(String title, String blurb, String icon, JComponent body) {
    }

    private SettingsPane() {
    }

    public static JComponent create(AppContext app) {
        CardLayout cards = new CardLayout();
        JPanel deck = new JPanel(cards);
        JLabel heading = new JLabel("Preferences");
        heading.setFont(heading.getFont().deriveFont(Font.PLAIN, Theme.size(18f)));
        JButton back = new JButton(Icons.get("arrow_back", 16));
        back.setEnabled(false);
        back.addActionListener(e -> {
            cards.show(deck, "list");
            heading.setText("Preferences");
            back.setEnabled(false);
        });

        Page[] pages = {
            new Page("My Preferences", "Adjust how this device is seen on the network", "person", myPreferences(app)),
            new Page("Display Preferences", "Adjust settings controlling the visual look & feel and data display",
                "desktop_windows", displayPreferences(app)),
            new Page("Network Preferences", "Adjust network parameters", "lan", networkPreferences(app)),
            new Page("GPS Preferences", "Choose where this device gets its position", "satellite_alt",
                gpsPreferences(app)),
            new Page("Tool Preferences", "Adjust preferences related to tools and plugins, including map service keys",
                "build", toolPreferences(app)),
            new Page("Control Preferences", "Adjust control options", "settings", later()),
            new Page("File & Directory Preferences", "Adjust file associations and directory locations", "folder",
                later()),
            new Page("Track Preferences", "Adjust how trails and tracks are recorded and displayed", "timeline",
                later()),
            new Page("Device Track Preferences", "Adjust device track styling options", "conversion_path", later()),
        };
        PaneKit.Stack list = new PaneKit.Stack();
        for (Page p : pages) {
            deck.add(p.body(), p.title());
            list.add(entry(p, () -> {
                cards.show(deck, p.title());
                heading.setText(p.title());
                back.setEnabled(true);
            }));
        }
        deck.add(list.scroller(), "list");
        cards.show(deck, "list");

        JPanel top = PaneKit.row(back, heading);
        return PaneKit.pane(top, deck);
    }

    // One row of the page list.
    private static JComponent entry(Page p, Runnable open) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.palette().line()),
            BorderFactory.createEmptyBorder(6, 4, 6, 4)));
        row.add(new JLabel(Icons.get(p.icon(), 26)), BorderLayout.WEST);
        JLabel text = sa.app.ui.PlainLabelUI.html("<html><b>" + p.title() + "</b><br>" + p.blurb() + "</html>");
        row.add(text, BorderLayout.CENTER);
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        row.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                open.run();
            }
        });
        return row;
    }

    private static JComponent myPreferences(AppContext app) {
        Settings s = app.settings;
        JTextField callsign = new JTextField(s.get(Settings.CALLSIGN, ""), 16);
        JComboBox<String> team = new JComboBox<>(Self.TEAMS.toArray(String[]::new));
        team.setSelectedItem(s.get(Settings.TEAM, "Cyan"));
        JComboBox<String> role = new JComboBox<>(Self.ROLES.toArray(String[]::new));
        role.setSelectedItem(s.get(Settings.ROLE, "Team Member"));
        JLabel saved = new JLabel(" ");
        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            String cs = callsign.getText().trim();
            if (cs.isEmpty()) {
                saved.setText("A callsign is needed.");
                return;
            }
            s.set(Settings.CALLSIGN, cs);
            s.set(Settings.TEAM, (String) team.getSelectedItem());
            s.set(Settings.ROLE, (String) role.getSelectedItem());
            app.self.setIdentity(cs, (String) team.getSelectedItem(), (String) role.getSelectedItem());
            saved.setText("Saved.");
        });
        return form(new String[] {"Callsign", "Team", "Role", ""}, callsign, team, role, PaneKit.row(save, saved));
    }

    // Display page with the coordinate format.
    private static JComponent displayPreferences(AppContext app) {
        Settings s = app.settings;
        JComboBox<String> format = new JComboBox<>(java.util.Arrays.stream(sa.core.coord.CoordFormat.values())
            .map(sa.core.coord.CoordFormat::label).toArray(String[]::new));
        format.setSelectedItem(sa.core.coord.CoordFormat.valueOf(s.get(Settings.COORD_FORMAT, "MGRS")).label());
        format.addActionListener(e -> s.set(Settings.COORD_FORMAT,
            sa.core.coord.CoordFormat.values()[format.getSelectedIndex()].name()));
        JComboBox<String> detail = new JComboBox<>(new String[] {"Sharp", "Standard"});
        detail.setSelectedIndex("standard".equals(s.get(Settings.MAP_DETAIL, "sharp")) ? 1 : 0);
        detail.addActionListener(e -> s.set(Settings.MAP_DETAIL, detail.getSelectedIndex() == 1 ? "standard" : "sharp"));
        JLabel note = PaneKit.hint("Sharp maps load about twice the imagery data of Standard. A change applies when"
            + " TAS II next starts.");
        return form(new String[] {"Coordinate display", "Map detail", ""}, format, detail, note);
    }

    private static JComponent networkPreferences(AppContext app) {
        JCheckBox mesh = new JCheckBox("Mesh SA on the local network (239.2.3.1:6969)",
            app.settings.getBool(Settings.MESH_ENABLED, true));
        mesh.addActionListener(e -> {
            app.comms.setMeshEnabled(mesh.isSelected());
            app.settings.set(Settings.MESH_ENABLED, Boolean.toString(mesh.isSelected()));
        });
        String ifaces = System.getProperty("sa.mesh.interfaces", "");
        return form(new String[] {"", "Interfaces"}, mesh,
            new JLabel(ifaces.isBlank() ? "every interface that is up" : ifaces));
    }

    // Builds the GPS Preferences page, where the position source is chosen.
    private static JComponent gpsPreferences(AppContext app) {
        Settings s = app.settings;
        JComboBox<GpsService.Kind> source = new JComboBox<>(GpsService.Kind.values());
        source.setSelectedItem(GpsService.Kind.of(s.get(GpsService.SOURCE, GpsService.Kind.AUTO.name())));
        JComboBox<String> port = new JComboBox<>();
        port.setEditable(true);
        port.setPrototypeDisplayValue("/dev/ttyUSB10");
        port.setSelectedItem(s.get(GpsService.PORT, ""));
        JButton find = new JButton("Find Ports");
        JComboBox<String> baud = new JComboBox<>(new String[] {"Auto", "4800", "9600", "19200", "38400", "57600",
            "115200"});
        String speed = s.get(GpsService.BAUD, "0");
        baud.setSelectedItem("0".equals(speed) ? "Auto" : speed);
        JTextField gpsd = new JTextField(s.get(GpsService.GPSD, GpsService.DEFAULT_GPSD), 16);
        JTextField tcp = new JTextField(s.get(GpsService.TCP, ""), 16);
        JTextField udp = new JTextField(s.get(GpsService.UDP, String.valueOf(GpsService.DEFAULT_UDP)), 6);
        JLabel status = PaneKit.hint(escaped(app.gps.status()));
        status.setForeground(Theme.palette().cyan());
        JButton apply = new JButton("Apply");
        Runnable enable = () -> {
            GpsService.Kind k = (GpsService.Kind) source.getSelectedItem();
            for (JComponent c : new JComponent[] {port, find, baud}) {
                c.setEnabled(k == GpsService.Kind.SERIAL);
            }
            gpsd.setEnabled(k == GpsService.Kind.GPSD);
            tcp.setEnabled(k == GpsService.Kind.TCP);
            udp.setEnabled(k == GpsService.Kind.UDP);
        };
        source.addActionListener(e -> enable.run());
        enable.run();
        find.addActionListener(e -> {
            find.setEnabled(false);
            Thread.ofVirtual().start(() -> {
                java.util.List<String[]> ports = GpsService.serialPorts();
                javax.swing.SwingUtilities.invokeLater(() -> {
                    Object chosen = port.getSelectedItem();
                    port.removeAllItems();
                    StringBuilder found = new StringBuilder();
                    for (String[] p : ports) {
                        port.addItem(p[0]);
                        found.append(found.isEmpty() ? "" : ", ").append(p[0]).append(" (").append(p[1]).append(')');
                    }
                    boolean kept = chosen != null && !chosen.toString().isBlank();
                    port.setSelectedItem(kept ? chosen : ports.isEmpty() ? "" : ports.get(0)[0]);
                    status.setText("<html>" + escaped(ports.isEmpty() ? "No serial ports found." : "Found " + found + ".") + "</html>");
                    enable.run();
                });
            });
        });
        apply.addActionListener(e -> {
            GpsService.Kind k = (GpsService.Kind) source.getSelectedItem();
            Object chosen = port.getSelectedItem();
            s.set(GpsService.SOURCE, k.name());
            s.set(GpsService.PORT, chosen == null ? "" : chosen.toString().strip());
            s.set(GpsService.BAUD, "Auto".equals(baud.getSelectedItem()) ? "0" : String.valueOf(baud.getSelectedItem()));
            s.set(GpsService.GPSD, gpsd.getText().strip());
            s.set(GpsService.TCP, tcp.getText().strip());
            s.set(GpsService.UDP, udp.getText().strip());
            app.gps.restart();
        });
        app.gps.addListener(() -> javax.swing.SwingUtilities.invokeLater(() -> status.setText("<html>" + escaped(app.gps.status()) + "</html>")));
        PaneKit.Stack page = new PaneKit.Stack();
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        page.add(form(new String[] {"Source", "Port", "Speed", "gpsd", "TCP server", "UDP port", ""},
            source, PaneKit.row(port, find), baud, gpsd, tcp, udp, PaneKit.row(apply)));
        page.add(status);
        page.add(PaneKit.hint("Automatic uses gpsd when it runs and USB receivers from u-blox, Garmin and GlobalSat."
            + " On Linux a serial receiver needs your user in the dialout group. Windows location also uses Wi-Fi"
            + " and network positioning, which can be off by hundreds of meters."));
        return page.scroller();
    }

    private static String escaped(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    // Builds the Tool Preferences page with a key field for each map provider.
    private static JComponent toolPreferences(AppContext app) {
        Settings s = app.settings;
        java.util.List<sa.app.maps.MapCatalog.Provider> providers = sa.app.maps.MapCatalog.PROVIDERS;
        JPasswordField[] inputs = new JPasswordField[providers.size()];
        PaneKit.Stack page = new PaneKit.Stack();
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        for (int i = 0; i < providers.size(); i++) {
            sa.app.maps.MapCatalog.Provider p = providers.get(i);
            inputs[i] = new JPasswordField(s.key(p.setting()));
            JPanel block = PaneKit.column();
            block.setBorder(BorderFactory.createEmptyBorder(0, 0, 10, 0));
            for (JComponent c : new JComponent[] {new JLabel(p.name() + " " + p.keyName()), inputs[i],
                PaneKit.hint(p.note()), PaneKit.link("Get a key", p.signupUrl())}) {
                c.setAlignmentX(Component.LEFT_ALIGNMENT);
                block.add(c);
            }
            page.add(block);
        }
        JLabel saved = new JLabel(" ");
        java.awt.Color normal = saved.getForeground();
        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            try {
                for (int i = 0; i < providers.size(); i++) {
                    s.setKey(providers.get(i).setting(), new String(inputs[i].getPassword()));
                }
                saved.setForeground(normal);
                saved.setText("Saved. Keyed maps are now available under Maps.");
            } catch (java.io.UncheckedIOException ex) {
                saved.setForeground(Theme.palette().alert());
                saved.setText(ex.getMessage());
            }
        });
        page.add(PaneKit.hint("Keys are kept in " + s.keysWhere() + "."));
        page.add(PaneKit.row(save, saved));
        return page.scroller();
    }

    private static JComponent later() {
        return PaneKit.pane(null, PaneKit.hint(PaneKit.LATER));
    }

    // Label and field grid for preference pages.
    private static JComponent form(String[] labels, JComponent... fields) {
        JPanel f = new JPanel(new GridBagLayout());
        f.setOpaque(false);
        for (int i = 0; i < fields.length; i++) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = i;
            c.gridx = 0;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(3, 0, 3, 8);
            f.add(new JLabel(labels[i]), c);
            c.gridx = 1;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            f.add(fields[i], c);
        }
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        wrap.add(f, BorderLayout.NORTH);
        return wrap;
    }
}
