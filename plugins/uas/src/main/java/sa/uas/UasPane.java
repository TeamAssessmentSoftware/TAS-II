package sa.uas;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.table.AbstractTableModel;

/** The UAS pane: connections to drones, the drones heard and what each is doing. */
final class UasPane {

    private static final String[] COLUMNS = {"Name", "Type", "Mode", "Armed", "Battery", "Height", "Speed", "Heading",
        "GPS", "Status"};
    private final UasPlugin plugin;
    private final JPanel page = new JPanel(new BorderLayout(0, 6));

    UasPane(UasPlugin plugin) {
        this.plugin = plugin;
        build();
    }

    JComponent component() {
        return page;
    }

    private void build() {
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setOpaque(false);

        JSpinner udpPort = new JSpinner(new SpinnerNumberModel(UasPlugin.PREFS.getInt(UasPlugin.UDP_PORT,
            UasPlugin.DEFAULT_PORT), 1, 65_535, 1));
        udpPort.setEditor(new JSpinner.NumberEditor(udpPort, "#"));
        JButton listen = new JButton("Listen");
        listen.setToolTipText("Receive MAVLink that a ground station, telemetry bridge or simulator sends to this port");
        listen.addActionListener(e -> plugin.listenUdp(((Number) udpPort.getValue()).intValue()));
        top.add(row(new JLabel("UDP port"), udpPort, listen));

        JTextField tcp = new JTextField("127.0.0.1:5760", 14);
        JButton connect = new JButton("Connect");
        connect.setToolTipText("Connect to a MAVLink server over TCP, such as a simulator or MAVLink router");
        connect.addActionListener(e -> {
            String[] hp = tcp.getText().trim().split(":");
            try {
                plugin.connectTcp(hp[0], Integer.parseInt(hp[1]));
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(page, "Enter host:port, such as 127.0.0.1:5760.", "UAS",
                    JOptionPane.WARNING_MESSAGE);
            }
        });
        top.add(row(new JLabel("TCP"), tcp, connect));

        JComboBox<String> serial = new JComboBox<>();
        JComboBox<Integer> baud = new JComboBox<>(new Integer[] {57_600, 115_200, 921_600, 9_600});
        JButton refreshPorts = new JButton("Refresh");
        refreshPorts.addActionListener(e -> fillPorts(serial));
        JButton open = new JButton("Open");
        open.setToolTipText("Read a telemetry radio or flight controller plugged into USB");
        open.addActionListener(e -> {
            if (serial.getSelectedItem() != null) {
                plugin.connectSerial((String) serial.getSelectedItem(), (Integer) baud.getSelectedItem());
            }
        });
        fillPorts(serial);
        top.add(row(new JLabel("Serial"), serial, baud, refreshPorts, open));

        JLabel linksLine = new JLabel(" ");
        JButton closeLinks = new JButton("Disconnect All");
        closeLinks.addActionListener(e -> plugin.links().forEach(plugin::close));
        top.add(row(linksLine, closeLinks));

        JTable table = new JTable(new AbstractTableModel() {
            @Override
            public int getRowCount() {
                return plugin.vehicles().size();
            }

            @Override
            public int getColumnCount() {
                return COLUMNS.length;
            }

            @Override
            public String getColumnName(int c) {
                return COLUMNS[c];
            }

            @Override
            public Object getValueAt(int r, int c) {
                List<Vehicle> all = plugin.vehicles();
                return r < all.size() ? cell(all.get(r), c) : "";
            }
        });
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        // Columns keep their width and the table scrolls sideways in a narrow pane.
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths = {80, 90, 70, 70, 90, 60, 70, 60, 60, 60};
        for (int c = 0; c < widths.length; c++) {
            table.getColumnModel().getColumn(c).setPreferredWidth(widths[c]);
        }
        plugin.addListener(() -> {
            int selected = table.getSelectedRow();
            ((AbstractTableModel) table.getModel()).fireTableDataChanged();
            if (selected >= 0 && selected < table.getRowCount()) {
                table.setRowSelectionInterval(selected, selected);
            }
            List<Link> links = plugin.links();
            linksLine.setText(links.isEmpty() ? "Not connected" : "Connected: "
                + String.join(", ", links.stream().map(l -> l.label).toList()));
        });

        JButton goTo = new JButton("Go To");
        goTo.addActionListener(e -> selected(table).filter(Vehicle::hasPosition)
            .ifPresent(v -> plugin.host().goTo(plugin.uid(v))));
        JButton rename = new JButton("Rename");
        rename.addActionListener(e -> selected(table).ifPresent(v -> {
            String name = JOptionPane.showInputDialog(page, "Name for system " + v.system + ":", v.name);
            if (name != null && !name.isBlank()) {
                v.name = name.strip();
                if (v.hasPosition()) {
                    plugin.republish(v);
                }
            }
        }));
        JButton forget = new JButton("Remove");
        forget.setToolTipText("Take the drone off the map until it is heard again");
        forget.addActionListener(e -> selected(table).ifPresent(plugin::forget));
        JCheckBox share = new JCheckBox("Share drones with the TAK network",
            UasPlugin.PREFS.getBoolean(UasPlugin.SHARE, true));
        share.setOpaque(false);
        share.addActionListener(e -> UasPlugin.PREFS.putBoolean(UasPlugin.SHARE, share.isSelected()));

        JPanel bottom = new JPanel();
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        bottom.setOpaque(false);
        bottom.add(row(goTo, rename, forget));
        bottom.add(row(share));
        javax.swing.JTextArea hint = new javax.swing.JTextArea("Works with MAVLink autopilots such as ArduPilot and PX4,"
            + " directly or through a ground station that forwards MAVLink. Drones show as friendly air tracks.");
        hint.setEditable(false);
        hint.setFocusable(false);
        hint.setLineWrap(true);
        hint.setWrapStyleWord(true);
        hint.setOpaque(false);
        hint.setForeground(new JLabel().getForeground().darker());
        hint.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        bottom.add(hint);

        page.add(top, BorderLayout.NORTH);
        page.add(new JScrollPane(table), BorderLayout.CENTER);
        page.add(bottom, BorderLayout.SOUTH);
    }

    private static Object cell(Vehicle v, int c) {
        return switch (c) {
            case 0 -> v.name;
            case 1 -> v.kind();
            case 2 -> v.modeName();
            case 3 -> v.type < 0 ? "" : v.armed ? "Armed" : "Disarmed";
            case 4 -> v.battery < 0 ? "" : v.battery + "%" + (Double.isNaN(v.volts) ? ""
                : String.format(Locale.ROOT, " %.1f V", v.volts));
            case 5 -> Double.isNaN(v.altHome) ? "" : String.format(Locale.ROOT, "%.0f m", v.altHome);
            case 6 -> Double.isNaN(v.groundSpeed) ? "" : String.format(Locale.ROOT, "%.0f km/h", v.groundSpeed * 3.6);
            case 7 -> Double.isNaN(v.heading) ? "" : String.format(Locale.ROOT, "%03.0f°", v.heading);
            case 8 -> v.fixType < 0 ? "" : (v.fixType >= 3 ? "3D" : v.fixType == 2 ? "2D" : "No fix") + " "
                + v.satellites;
            default -> v.lost(Instant.now()) ? "Lost" : "Active";
        };
    }

    private Optional<Vehicle> selected(JTable table) {
        int r = table.getSelectedRow();
        List<Vehicle> all = plugin.vehicles();
        return r < 0 || r >= all.size() ? Optional.empty() : Optional.of(all.get(r));
    }

    private static void fillPorts(JComboBox<String> box) {
        box.removeAllItems();
        try {
            for (String p : Link.Serial.ports()) {
                box.addItem(p);
            }
        } catch (RuntimeException | LinkageError e) {
            // No serial support on this computer.
        }
    }

    private static JPanel row(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        p.setOpaque(false);
        for (JComponent c : parts) {
            p.add(c);
        }
        return p;
    }

    /** The settings page shown in Plugin Preferences. */
    static JComponent preferences() {
        JPanel page = new JPanel(new GridBagLayout());
        page.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JSpinner port = new JSpinner(new SpinnerNumberModel(UasPlugin.PREFS.getInt(UasPlugin.UDP_PORT,
            UasPlugin.DEFAULT_PORT), 1, 65_535, 1));
        port.setEditor(new JSpinner.NumberEditor(port, "#"));
        port.addChangeListener(e -> UasPlugin.PREFS.putInt(UasPlugin.UDP_PORT, ((Number) port.getValue()).intValue()));
        JCheckBox listen = new JCheckBox("Listen on this UDP port when TAS II starts",
            UasPlugin.PREFS.getBoolean(UasPlugin.LISTEN, true));
        listen.addActionListener(e -> UasPlugin.PREFS.putBoolean(UasPlugin.LISTEN, listen.isSelected()));
        JCheckBox share = new JCheckBox("Share drones with the TAK network",
            UasPlugin.PREFS.getBoolean(UasPlugin.SHARE, true));
        share.addActionListener(e -> UasPlugin.PREFS.putBoolean(UasPlugin.SHARE, share.isSelected()));
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(4, 0, 4, 8);
        page.add(new JLabel("MAVLink UDP port"), c);
        c.gridx = 1;
        page.add(port, c);
        c.gridx = 0;
        c.gridy = 1;
        c.gridwidth = 2;
        page.add(listen, c);
        c.gridy = 2;
        page.add(share, c);
        c.gridy = 3;
        c.weighty = 1;
        page.add(new JLabel(" "), c);
        return page;
    }
}
