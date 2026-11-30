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
            new Page("Tool Preferences", "Adjust preferences related to tools and plugins, including map service keys",
                "build", toolPreferences(app)),
            new Page("Control Preferences", "Adjust when stale markers are removed", "history",
                controlPreferences(app)),
            new Page("File & Directory Preferences", "See and open the folders " + sa.app.Product.NAME + " keeps its"
                + " data in", "folder", fileDirectoryPreferences()),
            new Page("Track Preferences", "Adjust how trails and tracks are recorded and displayed", "timeline",
                trackPreferences(app)),
            new Page("Device Track Preferences", "Adjust how this device's own track is recorded and drawn",
                "route", deviceTrackPreferences(app)),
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
        JComboBox<String> type = new JComboBox<>(Self.DISPLAY_TYPES.stream().map(java.util.Map.Entry::getKey)
            .toArray(String[]::new));
        Self.DISPLAY_TYPES.stream().filter(t -> t.getValue().equals(app.self.type())).findFirst()
            .ifPresent(t -> type.setSelectedItem(t.getKey()));
        JTextField email = new JTextField(s.get(Settings.EMAIL, ""), 16);
        JTextField urn = new JTextField(s.get(Settings.URN, ""), 16);
        JLabel saved = new JLabel(" ");
        JButton save = new JButton("Save");
        save.addActionListener(e -> {
            String cs = callsign.getText().trim();
            String mail = email.getText().strip();
            if (cs.isEmpty()) {
                saved.setText("A callsign is needed.");
                return;
            }
            if (!mail.isEmpty() && !mail.matches("[^@\\s\"<>]+@[^@\\s\"<>]+\\.[^@\\s\"<>]+")) {
                saved.setText("That email address does not look right.");
                return;
            }
            String cot = Self.DISPLAY_TYPES.get(type.getSelectedIndex()).getValue();
            s.set(Settings.CALLSIGN, cs);
            s.set(Settings.TEAM, (String) team.getSelectedItem());
            s.set(Settings.ROLE, (String) role.getSelectedItem());
            s.set(Settings.SELF_TYPE, cot);
            s.set(Settings.EMAIL, mail);
            s.set(Settings.URN, urn.getText().strip());
            app.self.setProfile(cot, mail, urn.getText());
            app.self.setIdentity(cs, (String) team.getSelectedItem(), (String) role.getSelectedItem());
            saved.setText("Saved.");
        });
        JButton clone = new JButton("Prepare to Clone");
        clone.addActionListener(e -> {
            if (javax.swing.JOptionPane.showConfirmDialog(clone, "<html>A new device ID is made the next time "
                + sa.app.Product.NAME + " starts, so a copy of this installation does not share it.<br>Your"
                + " callsign and other settings stay.</html>", "Prepare to Clone", javax.swing.JOptionPane.OK_CANCEL_OPTION)
                == javax.swing.JOptionPane.OK_OPTION) {
                s.set(Settings.UID, "");
                saved.setText("A new device ID is made at the next start.");
            }
        });
        JComponent identity = form(new String[] {"Callsign", "Team", "Role", "Display type", "Email",
            "Unit reference number", "", ""}, callsign, team, role, type, email, urn, PaneKit.row(save, saved),
            PaneKit.row(clone));

        JCheckBox report = new JCheckBox("Send my location", s.getBool(Settings.REPORT_ON, true));
        JComboBox<String> strategy = new JComboBox<>(new String[] {"Dynamic", "Constant"});
        strategy.setSelectedIndex(s.getBool(Settings.REPORT_DYNAMIC, true) ? 0 : 1);
        javax.swing.JSpinner every = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            (int) s.getLong(Settings.REPORT_SECONDS, 15), 1, 3600, 1));
        Runnable applyReport = () -> {
            s.set(Settings.REPORT_ON, Boolean.toString(report.isSelected()));
            s.set(Settings.REPORT_DYNAMIC, Boolean.toString(strategy.getSelectedIndex() == 0));
            s.set(Settings.REPORT_SECONDS, every.getValue().toString());
            applyReporting(app);
        };
        report.addActionListener(e -> applyReport.run());
        strategy.addActionListener(e -> applyReport.run());
        every.addChangeListener(e -> applyReport.run());
        JComponent reporting = form(new String[] {"", "Strategy", "Report every (s)", ""}, report, strategy, every,
            PaneKit.hint("Dynamic also reports as soon as you move 5 m or more; Constant reports on the timer only."));

        PaneKit.Stack page = new PaneKit.Stack();
        page.add(new PaneKit.Section("Identity", identity));
        page.add(new PaneKit.Section("Location Preferences", gpsPreferences(app)));
        page.add(new PaneKit.Section("Reporting Preferences", reporting));
        return page.scroller();
    }

    /** Applies the saved reporting settings to the position beacon. */
    public static void applyReporting(AppContext app) {
        Settings s = app.settings;
        app.comms.setReporting(s.getBool(Settings.REPORT_ON, true), s.getLong(Settings.REPORT_SECONDS, 15),
            s.getBool(Settings.REPORT_DYNAMIC, true));
    }

    // Shows the folders the app keeps its data in, each with an Open button.
    private static JComponent fileDirectoryPreferences() {
        java.nio.file.Path[] dirs = {sa.app.Product.dataDir(), sa.app.ProjectFiles.folder(), DataPackagesPane.folder(),
            sa.app.Product.cacheDir()};
        String[] names = {"Data", "Projects", "Data packages", "Map cache"};
        JComponent[] rows = new JComponent[dirs.length];
        for (int i = 0; i < dirs.length; i++) {
            java.nio.file.Path d = dirs[i];
            JButton open = new JButton("Open");
            open.addActionListener(e -> {
                try {
                    java.nio.file.Files.createDirectories(d);
                    java.awt.Desktop.getDesktop().open(d.toFile());
                } catch (java.io.IOException | UnsupportedOperationException ex) {
                    open.setToolTipText("Cannot open it here: " + ex.getMessage());
                }
            });
            JLabel path = new JLabel(d.toString());
            path.setToolTipText(d.toString());
            rows[i] = PaneKit.stretch(new JComponent[] {path}, open);
        }
        return form(names, rows);
    }

    // Trail color, width and the smallest move that adds a point.
    private static JComponent trackPreferences(AppContext app) {
        Settings s = app.settings;
        JButton color = new JButton(" ");
        color.setBackground(new java.awt.Color((int) s.getLong(Settings.TRACK_COLOR, 0xFFFFD54FL), true));
        color.addActionListener(e -> {
            java.awt.Color c = javax.swing.JColorChooser.showDialog(color, "Trail Color", color.getBackground());
            if (c != null) {
                color.setBackground(c);
                s.set(Settings.TRACK_COLOR, Long.toString(c.getRGB() & 0xFFFFFFFFL));
                applyTracks(app);
            }
        });
        javax.swing.JSpinner width = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            Double.parseDouble(s.get(Settings.TRACK_WIDTH, "2.5")), 1.0, 10.0, 0.5));
        width.addChangeListener(e -> {
            s.set(Settings.TRACK_WIDTH, width.getValue().toString());
            applyTracks(app);
        });
        javax.swing.JSpinner step = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            Double.parseDouble(s.get(Settings.TRACK_STEP, "2")), 0.0, 1000.0, 1.0));
        step.addChangeListener(e -> {
            s.set(Settings.TRACK_STEP, step.getValue().toString());
            applyTracks(app);
        });
        return form(new String[] {"Trail color", "Line width", "Smallest move (m)"}, color, width, step);
    }

    /** Applies the saved trail settings. */
    public static void applyTracks(AppContext app) {
        Settings s = app.settings;
        sa.app.globe.GlobePane.trackColor = new java.awt.Color((int) s.getLong(Settings.TRACK_COLOR, 0xFFFFD54FL), true);
        try {
            sa.app.globe.GlobePane.trackWidth = Float.parseFloat(s.get(Settings.TRACK_WIDTH, "2.5"));
            app.drawings.tracks.setMinStep(Double.parseDouble(s.get(Settings.TRACK_STEP, "2")));
        } catch (NumberFormatException e) {
            app.drawings.tracks.setMinStep(sa.app.model.Tracks.MIN_STEP_METERS);
        }
        app.workspace.globes().forEach(java.awt.Component::repaint);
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
        JCheckBox center = new JCheckBox("Radial Wheel Center on Click", s.getBool(Settings.RADIAL_CENTER, true));
        center.addActionListener(e -> {
            s.set(Settings.RADIAL_CENTER, Boolean.toString(center.isSelected()));
            sa.app.globe.GlobePane.setCenterOnClick(center.isSelected());
        });
        JCheckBox labels = new JCheckBox("Show Shape Labels", s.getBool(Settings.SHOW_SHAPE_LABELS, false));
        labels.addActionListener(e -> {
            s.set(Settings.SHOW_SHAPE_LABELS, Boolean.toString(labels.isSelected()));
            sa.app.globe.ItemGraphics.showShapeLabels = labels.isSelected();
            app.workspace.globes().forEach(java.awt.Component::repaint);
        });
        JCheckBox popups = new JCheckBox("Show notification popups", s.getBool(Settings.NOTIFY_POPUPS, true));
        popups.addActionListener(e -> s.set(Settings.NOTIFY_POPUPS, Boolean.toString(popups.isSelected())));
        javax.swing.JSpinner seconds = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            (int) Math.max(1, s.getLong(Settings.NOTIFY_MILLIS, 4000) / 1000), 1, 60, 1));
        seconds.addChangeListener(e -> s.set(Settings.NOTIFY_MILLIS, Long.toString(((Number) seconds.getValue())
            .longValue() * 1000)));
        JComboBox<String> range = new JComboBox<>(new String[] {"Metric (m, km)", "Imperial (ft, mi)", "Nautical (nm)"});
        range.setSelectedIndex(sa.core.geo.Units.range().ordinal());
        JComboBox<String> bearing = new JComboBox<>(new String[] {"Degrees", "Mils"});
        bearing.setSelectedIndex(sa.core.geo.Units.bearing().ordinal());
        Runnable units = () -> {
            s.set(Settings.RANGE_UNITS, sa.core.geo.Units.Range.values()[range.getSelectedIndex()].name());
            s.set(Settings.BEARING_UNITS, sa.core.geo.Units.Bearing.values()[bearing.getSelectedIndex()].name());
            applyUnits(app);
        };
        JComboBox<String> north = new JComboBox<>(new String[] {"True North", "Magnetic North", "Grid North"});
        north.setSelectedIndex(sa.core.geo.Units.north().ordinal());
        JComboBox<String> altitude = new JComboBox<>(new String[] {"Meters", "Feet"});
        altitude.setSelectedIndex(sa.core.geo.Units.altitude().ordinal());
        JComboBox<String> speed = new JComboBox<>(new String[] {"Kilometers per hour", "Miles per hour", "Knots",
            "Meters per second"});
        speed.setSelectedIndex(sa.core.geo.Units.speed().ordinal());
        Runnable more = () -> {
            s.set(Settings.NORTH_REFERENCE, sa.core.geo.Units.North.values()[north.getSelectedIndex()].name());
            s.set(Settings.ALTITUDE_UNITS, sa.core.geo.Units.Altitude.values()[altitude.getSelectedIndex()].name());
            s.set(Settings.SPEED_UNITS, sa.core.geo.Units.Speed.values()[speed.getSelectedIndex()].name());
            applyUnits(app);
        };
        range.addActionListener(e -> units.run());
        bearing.addActionListener(e -> units.run());
        for (JComboBox<String> c : java.util.List.of(north, altitude, speed)) {
            c.addActionListener(e -> more.run());
        }
        JComponent unitForm = form(new String[] {"Coordinate display", "Bearing units", "North reference",
            "Range units", "Altitude units", "Speed units", ""}, format, bearing, north, range, altitude, speed,
            PaneKit.hint("Magnetic north uses the World Magnetic Model 2025 from NOAA."));
        JComponent overlay = form(new String[] {"", "", "", "Popup seconds"}, center, labels, popups, seconds);
        JComponent map = form(new String[] {"Map detail", ""}, detail, note);
        PaneKit.Stack page = new PaneKit.Stack();
        page.add(new PaneKit.Section("Unit Display Format", unitForm));
        page.add(new PaneKit.Section("Overlay Preferences", overlay));
        page.add(new PaneKit.Section("Map Preferences", map));
        return page.scroller();
    }

    /** Applies the saved range and bearing units. */
    public static void applyUnits(AppContext app) {
        sa.core.geo.Units.Range r;
        sa.core.geo.Units.Bearing b;
        try {
            r = sa.core.geo.Units.Range.valueOf(app.settings.get(Settings.RANGE_UNITS, "METRIC"));
            b = sa.core.geo.Units.Bearing.valueOf(app.settings.get(Settings.BEARING_UNITS, "DEGREES"));
        } catch (IllegalArgumentException e) {
            r = sa.core.geo.Units.Range.METRIC;
            b = sa.core.geo.Units.Bearing.DEGREES;
        }
        sa.core.geo.Units.set(r, b);
        sa.core.geo.Units.set(pick(sa.core.geo.Units.North.class, app.settings.get(Settings.NORTH_REFERENCE, "")),
            pick(sa.core.geo.Units.Altitude.class, app.settings.get(Settings.ALTITUDE_UNITS, "")),
            pick(sa.core.geo.Units.Speed.class, app.settings.get(Settings.SPEED_UNITS, "")));
        app.workspace.globes().forEach(java.awt.Component::repaint);
    }

    // Reads a saved choice, or null when it is missing or unknown.
    private static <E extends Enum<E>> E pick(Class<E> type, String name) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // Options for removing markers that have gone stale.
    private static JComponent controlPreferences(AppContext app) {
        Settings s = app.settings;
        JCheckBox markers = new JCheckBox("Expire non-archived markers on stale-out", s.getBool(Settings.EXPIRE_STALE, true));
        JCheckBox unknown = new JCheckBox("Expire unknown markers on stale-out", s.getBool(Settings.EXPIRE_UNKNOWN, true));
        javax.swing.JSpinner minutes = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            (int) Math.min(10_080, Math.max(0, s.getLong(Settings.EXPIRE_MINUTES, 60))), 0, 10_080, 5));
        Runnable apply = () -> {
            s.set(Settings.EXPIRE_STALE, Boolean.toString(markers.isSelected()));
            s.set(Settings.EXPIRE_UNKNOWN, Boolean.toString(unknown.isSelected()));
            s.set(Settings.EXPIRE_MINUTES, minutes.getValue().toString());
            applyControl(app);
        };
        markers.addActionListener(e -> apply.run());
        unknown.addActionListener(e -> apply.run());
        minutes.addChangeListener(e -> apply.run());
        return form(new String[] {"", "", "Remove after stale (min)", ""}, markers, unknown, minutes,
            PaneKit.hint("Markers received from others are removed once they have been stale this long. Archived"
                + " markers stay."));
    }

    // Styling and recording of our own device track.
    private static JComponent deviceTrackPreferences(AppContext app) {
        Settings s = app.settings;
        JCheckBox record = new JCheckBox("Record my device track", s.getBool(Settings.DEVICE_TRACK_RECORD, false));
        JButton color = new JButton(" ");
        color.setBackground(new java.awt.Color((int) s.getLong(Settings.DEVICE_TRACK_COLOR, 0xFF00E5FFL), true));
        color.addActionListener(e -> {
            java.awt.Color c = javax.swing.JColorChooser.showDialog(color, "Device Track Color", color.getBackground());
            if (c != null) {
                color.setBackground(c);
                s.set(Settings.DEVICE_TRACK_COLOR, Long.toString(c.getRGB() & 0xFFFFFFFFL));
                applyControl(app);
            }
        });
        javax.swing.JSpinner width = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            parse(s.get(Settings.DEVICE_TRACK_WIDTH, "3"), 3), 1.0, 10.0, 0.5));
        width.addChangeListener(e -> {
            s.set(Settings.DEVICE_TRACK_WIDTH, width.getValue().toString());
            applyControl(app);
        });
        record.addActionListener(e -> {
            s.set(Settings.DEVICE_TRACK_RECORD, Boolean.toString(record.isSelected()));
            applyControl(app);
        });
        return form(new String[] {"", "Track color", "Line width"}, record, color, width);
    }

    private static double parse(String text, double fallback) {
        try {
            double v = Double.parseDouble(text);
            return Double.isFinite(v) ? Math.min(10, Math.max(1, v)) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Applies the saved stale-out and device track settings. */
    public static void applyControl(AppContext app) {
        Settings s = app.settings;
        app.comms.setExpiry(s.getBool(Settings.EXPIRE_STALE, true), s.getBool(Settings.EXPIRE_UNKNOWN, true),
            s.getLong(Settings.EXPIRE_MINUTES, 60));
        sa.app.globe.GlobePane.deviceTrackColor = new java.awt.Color((int) s.getLong(Settings.DEVICE_TRACK_COLOR,
            0xFF00E5FFL), true);
        sa.app.globe.GlobePane.deviceTrackWidth = (float) parse(s.get(Settings.DEVICE_TRACK_WIDTH, "3"), 3);
        boolean record = s.getBool(Settings.DEVICE_TRACK_RECORD, false);
        if (record && !app.drawings.tracks.isRecording(app.self.uid())) {
            app.drawings.tracks.start(app.self.uid(), app.self.callsign());
        } else if (!record && app.drawings.tracks.isRecording(app.self.uid())) {
            app.drawings.tracks.stop(app.self.uid());
        }
        app.workspace.globes().forEach(java.awt.Component::repaint);
    }

    private static JComponent networkPreferences(AppContext app) {
        Settings s = app.settings;
        JCheckBox mesh = new JCheckBox("Mesh SA (239.2.3.1:6969)",
            s.getBool(Settings.MESH_ENABLED, true));
        mesh.addActionListener(e -> {
            app.comms.setMeshEnabled(mesh.isSelected());
            s.set(Settings.MESH_ENABLED, Boolean.toString(mesh.isSelected()));
        });
        String ifaces = System.getProperty("sa.mesh.interfaces", "");
        int port = app.comms.directPort();
        JComponent general = form(new String[] {"This computer", "", "Interfaces", "Direct TCP port", "TAK Servers"},
            new JLabel(String.join(", ", addresses())), mesh,
            new JLabel(ifaces.isBlank() ? "every interface that is up" : ifaces),
            new JLabel(port > 0 ? port + " (chats and alerts sent straight to this device)" : "not open"),
            PaneKit.command("Open TAK Server", "dns", () -> app.docks.setOpen("takserver", true)));

        JCheckBox systemCas = new JCheckBox("Also trust the system certificate authorities",
            s.getBool(Settings.TRUST_SYSTEM_CAS, false));
        systemCas.addActionListener(e -> {
            s.set(Settings.TRUST_SYSTEM_CAS, Boolean.toString(systemCas.isSelected()));
            applyNetwork(app);
        });
        JComponent tls = form(new String[] {"", ""}, systemCas, PaneKit.hint("For servers set up with their own"
            + " trust store. Takes effect the next time a server connects."));

        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(
            new Object[] {"On", "Port"}, 0) {
            @Override
            public Class<?> getColumnClass(int c) {
                return c == 0 ? Boolean.class : String.class;
            }

            @Override
            public boolean isCellEditable(int r, int c) {
                return c == 0;
            }
        };
        java.util.List<sa.net.CotPorts.Port> list = new java.util.ArrayList<>(savedPorts(s));
        JLabel status = PaneKit.hint(" ");
        Runnable reload = () -> {
            model.setRowCount(0);
            list.forEach(p -> model.addRow(new Object[] {p.enabled(), p.label()}));
        };
        Runnable save = () -> {
            s.set(Settings.NET_PORTS, String.join("\n", list.stream().map(Object::toString).toList()));
            java.util.List<String> problems = applyNetwork(app);
            status.setText(problems.isEmpty() ? " " : "<html>" + escaped(String.join("; ", problems)) + "</html>");
        };
        reload.run();
        model.addTableModelListener(e -> {
            int r = e.getFirstRow();
            if (e.getColumn() == 0 && r >= 0 && r < list.size()) {
                sa.net.CotPorts.Port p = list.get(r);
                list.set(r, new sa.net.CotPorts.Port(p.direction(), p.protocol(), p.host(), p.port(),
                    Boolean.TRUE.equals(model.getValueAt(r, 0))));
                save.run();
            }
        });
        javax.swing.JTable table = new javax.swing.JTable(model);
        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.setPreferredScrollableViewportSize(new java.awt.Dimension(300, 110));
        JButton add = new JButton("Add");
        add.addActionListener(e -> addPort(table, list, reload, save));
        JButton remove = new JButton("Remove");
        remove.addActionListener(e -> {
            int r = table.getSelectedRow();
            if (r >= 0 && r < list.size()) {
                list.remove(r);
                reload.run();
                save.run();
            }
        });
        JPanel io = PaneKit.column();
        for (JComponent c : new JComponent[] {new javax.swing.JScrollPane(table), PaneKit.row(add, remove), status,
            PaneKit.hint("Inputs listen for CoT on a UDP port, or join a multicast group when one is given. Outputs"
                + " copy everything this device sends to a host over UDP or TCP.")}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            io.add(c);
        }
        io.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));

        PaneKit.Stack page = new PaneKit.Stack();
        page.add(new PaneKit.Section("Network", general));
        page.add(new PaneKit.Section("Input/Output Management", io));
        page.add(new PaneKit.Section("Certificates", tls));
        return page.scroller();
    }

    // Asks for a new input or output and adds it to the list.
    private static void addPort(JComponent parent, java.util.List<sa.net.CotPorts.Port> list, Runnable reload,
                                Runnable save) {
        JComboBox<String> kind = new JComboBox<>(new String[] {"UDP input", "UDP output", "TCP output"});
        JTextField host = new JTextField(16);
        javax.swing.JSpinner number = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(4242, 1, 65_535, 1));
        number.setEditor(new javax.swing.JSpinner.NumberEditor(number, "#"));
        JComponent f = form(new String[] {"Type", "Host or group", "Port", ""}, kind, host, number,
            PaneKit.hint("Leave the host empty for an input on every local address."));
        if (javax.swing.JOptionPane.showConfirmDialog(parent, f, "Add Input or Output",
            javax.swing.JOptionPane.OK_CANCEL_OPTION, javax.swing.JOptionPane.PLAIN_MESSAGE)
            != javax.swing.JOptionPane.OK_OPTION) {
            return;
        }
        int k = kind.getSelectedIndex();
        try {
            list.add(new sa.net.CotPorts.Port(k == 0 ? sa.net.CotPorts.Direction.INPUT : sa.net.CotPorts.Direction.OUTPUT,
                k == 2 ? sa.net.CotPorts.Protocol.TCP : sa.net.CotPorts.Protocol.UDP, host.getText(),
                ((Number) number.getValue()).intValue(), true));
        } catch (IllegalArgumentException ex) {
            javax.swing.JOptionPane.showMessageDialog(parent, ex.getMessage(), "Add Input or Output",
                javax.swing.JOptionPane.WARNING_MESSAGE);
            return;
        }
        reload.run();
        save.run();
    }

    private static java.util.List<sa.net.CotPorts.Port> savedPorts(Settings s) {
        java.util.List<sa.net.CotPorts.Port> out = new java.util.ArrayList<>();
        for (String line : s.get(Settings.NET_PORTS, "").split("\n")) {
            if (!line.isBlank()) {
                try {
                    out.add(sa.net.CotPorts.Port.parse(line));
                } catch (IllegalArgumentException ignored) {
                    // A damaged line is dropped.
                }
            }
        }
        return out;
    }

    /** Applies the saved inputs, outputs and certificate options, returning a line for each port that failed. */
    public static java.util.List<String> applyNetwork(AppContext app) {
        sa.net.TakServerConnection.trustSystemCas = app.settings.getBool(Settings.TRUST_SYSTEM_CAS, false);
        return app.comms.setPorts(savedPorts(app.settings));
    }

    // The IPv4 addresses of this computer's network interfaces that are up.
    private static java.util.List<String> addresses() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            for (java.net.NetworkInterface n : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (n.isUp() && !n.isLoopback()) {
                    for (java.net.InetAddress a : java.util.Collections.list(n.getInetAddresses())) {
                        if (a instanceof java.net.Inet4Address) {
                            out.add(a.getHostAddress());
                        }
                    }
                }
            }
        } catch (java.net.SocketException ignored) {
            // No interfaces to show.
        }
        return out.isEmpty() ? java.util.List.of("no network") : out;
    }

    // Builds the GPS Preferences page, where the position source is chosen.
    static JComponent gpsPreferences(AppContext app) {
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
        JPanel keys = PaneKit.column();
        keys.add(page);

        PaneKit.Stack all = new PaneKit.Stack();
        all.add(new PaneKit.Section("Bloodhound", bloodhoundPreferences(app)));
        JCheckBox loadOnImport = new JCheckBox("Load items when importing",
            s.getBool(Settings.PACKAGES_LOAD_ON_IMPORT, true));
        loadOnImport.addActionListener(e -> s.set(Settings.PACKAGES_LOAD_ON_IMPORT,
            Boolean.toString(loadOnImport.isSelected())));
        all.add(new PaneKit.Section("Data Packages", form(new String[] {""}, loadOnImport)));
        javax.swing.JSpinner refresh = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            (int) Math.min(1440, Math.max(0, s.getLong(Settings.DATASYNC_REFRESH_MINUTES, 0))), 0, 1440, 1));
        refresh.addChangeListener(e -> s.set(Settings.DATASYNC_REFRESH_MINUTES, refresh.getValue().toString()));
        all.add(new PaneKit.Section("Data Sync", form(new String[] {"Refresh feeds every (min)", ""}, refresh,
            PaneKit.hint("0 refreshes only when you press Refresh."))));
        JComboBox<String> affiliation = new JComboBox<>(SymbolPane.AFFILIATIONS);
        affiliation.setSelectedIndex((int) Math.min(3, Math.max(0, s.getLong(Settings.SYMBOL_AFFILIATION, 0))));
        affiliation.addActionListener(e -> s.set(Settings.SYMBOL_AFFILIATION,
            Integer.toString(affiliation.getSelectedIndex())));
        all.add(new PaneKit.Section("MilStd2525", form(new String[] {"Default affiliation", ""}, affiliation,
            PaneKit.hint("Used when the 2525 pane opens."))));
        all.add(new PaneKit.Section("Map Service Keys", keys));
        return all.scroller();
    }

    // Bloodhound line color and the ranges where it turns yellow and red.
    private static JComponent bloodhoundPreferences(AppContext app) {
        Settings s = app.settings;
        JButton color = new JButton(" ");
        color.setBackground(new java.awt.Color((int) s.getLong(Settings.BLOODHOUND_COLOR, 0xFFFF9800L), true));
        color.addActionListener(e -> {
            java.awt.Color c = javax.swing.JColorChooser.showDialog(color, "Bloodhound Color", color.getBackground());
            if (c != null) {
                color.setBackground(c);
                s.set(Settings.BLOODHOUND_COLOR, Long.toString(c.getRGB() & 0xFFFFFFFFL));
                applyTools(app);
            }
        });
        javax.swing.JSpinner outer = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            (int) Math.max(0, s.getLong(Settings.BLOODHOUND_OUTER, 0)), 0, 1_000_000, 50));
        javax.swing.JSpinner inner = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
            (int) Math.max(0, s.getLong(Settings.BLOODHOUND_INNER, 0)), 0, 1_000_000, 50));
        javax.swing.event.ChangeListener save = e -> {
            s.set(Settings.BLOODHOUND_OUTER, outer.getValue().toString());
            s.set(Settings.BLOODHOUND_INNER, inner.getValue().toString());
            applyTools(app);
        };
        outer.addChangeListener(save);
        inner.addChangeListener(save);
        return form(new String[] {"Line color", "Yellow within (m)", "Red within (m)", ""}, color, outer, inner,
            PaneKit.hint("0 keeps the line in its own color."));
    }

    /** Applies the saved tool settings. */
    public static void applyTools(AppContext app) {
        Settings s = app.settings;
        sa.app.globe.ItemGraphics.bloodhoundColor = new java.awt.Color((int) s.getLong(Settings.BLOODHOUND_COLOR,
            0xFFFF9800L), true);
        sa.app.globe.ItemGraphics.bloodhoundOuter = Math.max(0, s.getLong(Settings.BLOODHOUND_OUTER, 0));
        sa.app.globe.ItemGraphics.bloodhoundInner = Math.max(0, s.getLong(Settings.BLOODHOUND_INNER, 0));
        app.workspace.globes().forEach(java.awt.Component::repaint);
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
            if (labels[i].isEmpty()) {
                c.gridwidth = 2;
            } else {
                f.add(new JLabel(labels[i]), c);
                c.gridx = 1;
            }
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
