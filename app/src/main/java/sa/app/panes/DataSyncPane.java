package sa.app.panes;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.comms.MissionApi;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.net.TakServerConnection;

/** Data Sync pane listing a TAK Server's feeds to create, subscribe to and load. */
public final class DataSyncPane {

    private static final String SUBSCRIBED = "datasync.subscribed";

    private DataSyncPane() {
    }

    // One feed row with the server it came from.
    private record Row(String server, MissionApi.Feed feed) {
    }

    public static JComponent create(AppContext app) {
        DefaultTableModel model = new DefaultTableModel(new String[] {"Feed", "Server", "Items", "Subscribed"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        JTextField search = new JTextField(8);
        search.putClientProperty("JTextField.placeholderText", "Search");
        JComboBox<String> servers = new JComboBox<>();
        JComboBox<String> status = new JComboBox<>(new String[] {"All feeds", "Subscribed", "Not subscribed"});
        JComboBox<String> sort = new JComboBox<>(new String[] {"Sort by name", "Sort by items"});
        JLabel note = PaneKit.hint("Connect to a TAK Server, then Refresh.");
        List<Row> all = new ArrayList<>();
        List<Row> shown = new ArrayList<>();
        Set<String> subscribed = new LinkedHashSet<>(List.of(app.settings.get(SUBSCRIBED, "").split("\n")));
        subscribed.remove("");

        // Shows the feeds that pass the search, server and status filters.
        Runnable filter = () -> {
            String q = search.getText().trim().toLowerCase(Locale.ROOT);
            String srv = (String) servers.getSelectedItem();
            shown.clear();
            for (Row r : all) {
                boolean sub = subscribed.contains(key(r));
                if ((q.isEmpty() || r.feed().name().toLowerCase(Locale.ROOT).contains(q))
                    && (srv == null || srv.startsWith("<") || srv.equals(r.server()))
                    && (status.getSelectedIndex() == 0 || (status.getSelectedIndex() == 1) == sub)) {
                    shown.add(r);
                }
            }
            shown.sort(sort.getSelectedIndex() == 0
                ? java.util.Comparator.comparing((Row r) -> r.feed().name().toLowerCase(Locale.ROOT))
                : java.util.Comparator.comparingInt((Row r) -> -r.feed().items()));
            model.setRowCount(0);
            for (Row r : shown) {
                model.addRow(new Object[] {r.feed().name(), r.server(), r.feed().items(),
                    subscribed.contains(key(r)) ? "Yes" : "No"});
            }
        };
        // Asks every connected server for its feeds.
        Runnable refresh = () -> {
            List<TakServerConnection> conns = new ArrayList<>(app.comms.servers().values());
            if (conns.isEmpty()) {
                note.setText("No TAK Server is set up. Add one in TAK Server.");
                return;
            }
            note.setText("Asking " + conns.size() + (conns.size() == 1 ? " server" : " servers") + " for feeds...");
            Thread.ofVirtual().name("datasync-list").start(() -> {
                List<Row> rows = new ArrayList<>();
                List<String> problems = new ArrayList<>();
                for (TakServerConnection c : conns) {
                    try {
                        for (MissionApi.Feed f : api(app, c).list()) {
                            rows.add(new Row(c.config().label(), f));
                        }
                    } catch (java.io.IOException | RuntimeException e) {
                        problems.add(c.config().label() + ": " + e.getMessage());
                    }
                }
                SwingUtilities.invokeLater(() -> {
                    all.clear();
                    all.addAll(rows);
                    String keep = (String) servers.getSelectedItem();
                    servers.removeAllItems();
                    servers.addItem("<All servers>");
                    conns.forEach(c -> servers.addItem(c.config().label()));
                    if (keep != null) {
                        servers.setSelectedItem(keep);
                    }
                    filter.run();
                    note.setText(problems.isEmpty() ? rows.size() + " feeds" : String.join("; ", problems));
                });
            });
        };
        JButton reload = PaneKit.tool("refresh", null, "Refresh", refresh);
        // Refreshes on its own at the interval set in Tool Preferences while a server is connected.
        long[] last = {System.currentTimeMillis()};
        javax.swing.Timer auto = new javax.swing.Timer(30_000, e -> {
            long minutes = app.settings.getLong(sa.app.Settings.DATASYNC_REFRESH_MINUTES, 0);
            if (minutes > 0 && table.isShowing() && !app.comms.servers().isEmpty()
                && System.currentTimeMillis() - last[0] >= minutes * 60_000) {
                last[0] = System.currentTimeMillis();
                refresh.run();
            }
        });
        auto.start();
        JButton port = PaneKit.tool("settings", null, "Set a server's API port", () -> {
            List<TakServerConnection> conns = new ArrayList<>(app.comms.servers().values());
            if (conns.isEmpty()) {
                note.setText("No TAK Server is set up. Add one in TAK Server.");
                return;
            }
            JComboBox<String> where = new JComboBox<>(conns.stream().map(c -> c.config().label()).toArray(String[]::new));
            javax.swing.JSpinner number = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
                portOf(app, conns.get(0)), 1, 65_535, 1));
            number.setEditor(new javax.swing.JSpinner.NumberEditor(number, "#"));
            where.addActionListener(e -> number.setValue(portOf(app, conns.get(where.getSelectedIndex()))));
            JPanel form = PaneKit.column();
            form.add(PaneKit.stretch(new JLabel("Server"), new JComponent[] {where}));
            form.add(PaneKit.stretch(new JLabel("API port"), new JComponent[] {number}));
            if (JOptionPane.showConfirmDialog(table, form, "API Port", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                app.settings.set("datasync.port." + conns.get(where.getSelectedIndex()).config().label(),
                    String.valueOf(number.getValue()));
                refresh.run();
            }
        });
        JButton createFeed = PaneKit.tool("add", "Create Feed", "Create a feed on a server", () -> {
            List<TakServerConnection> conns = new ArrayList<>(app.comms.servers().values());
            if (conns.isEmpty()) {
                note.setText("No TAK Server is set up. Add one in TAK Server.");
                return;
            }
            JTextField name = new JTextField(18);
            JTextField description = new JTextField(18);
            JComboBox<String> where = new JComboBox<>(conns.stream().map(c -> c.config().label()).toArray(String[]::new));
            PaneKit.focusWhenShown(name);
            JPanel form = PaneKit.column();
            form.add(PaneKit.stretch(new JLabel("Name"), new JComponent[] {name}));
            form.add(PaneKit.stretch(new JLabel("Description"), new JComponent[] {description}));
            form.add(PaneKit.stretch(new JLabel("Server"), new JComponent[] {where}));
            if (JOptionPane.showConfirmDialog(table, form, "Create Feed", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION || name.getText().isBlank()) {
                return;
            }
            TakServerConnection c = conns.get(where.getSelectedIndex());
            run(app, note, () -> api(app, c).create(name.getText().strip(), description.getText().strip()),
                "Created " + name.getText().strip(), refresh);
        });
        JButton subscribe = PaneKit.command("Subscribe", "notifications", () -> selected(table, shown).ifPresent(r ->
            server(app, r).ifPresent(c -> run(app, note, () -> {
                api(app, c).subscribe(r.feed().name());
                subscribed.add(key(r));
                app.settings.set(SUBSCRIBED, String.join("\n", subscribed));
            }, "Subscribed to " + r.feed().name(), filter))));
        JButton unsubscribe = PaneKit.command("Unsubscribe", "notifications_off", () -> selected(table, shown)
            .ifPresent(r -> server(app, r).ifPresent(c -> run(app, note, () -> {
                api(app, c).unsubscribe(r.feed().name());
                subscribed.remove(key(r));
                app.settings.set(SUBSCRIBED, String.join("\n", subscribed));
            }, "Unsubscribed from " + r.feed().name(), filter))));
        JButton load = PaneKit.command("Load Items", "map", () -> selected(table, shown).ifPresent(r ->
            server(app, r).ifPresent(c -> Thread.ofVirtual().name("datasync-items").start(() -> {
                try {
                    var events = api(app, c).items(r.feed().name());
                    SwingUtilities.invokeLater(() -> {
                        events.forEach(e -> app.store.put(MapItem.from(e, MapItem.Origin.SERVER)));
                        note.setText("Loaded " + events.size() + " items from " + r.feed().name());
                    });
                } catch (java.io.IOException | RuntimeException e) {
                    SwingUtilities.invokeLater(() -> note.setText("Cannot load items: " + e.getMessage()));
                }
            }))));
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                filter.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                filter.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                filter.run();
            }
        });
        servers.addActionListener(e -> filter.run());
        status.addActionListener(e -> filter.run());
        sort.addActionListener(e -> filter.run());
        servers.addItem("<All servers>");

        JPanel top = PaneKit.column();
        top.add(PaneKit.stretch(new JComponent[] {search}, createFeed, reload, port));
        top.add(PaneKit.stretch(new JComponent[] {servers, status, sort}));
        JPanel bottom = PaneKit.column();
        bottom.add(PaneKit.trailing(subscribe, unsubscribe, load));
        bottom.add(note);
        JPanel center = new JPanel(new java.awt.BorderLayout());
        center.setOpaque(false);
        center.add(new JScrollPane(table), java.awt.BorderLayout.CENTER);
        center.add(bottom, java.awt.BorderLayout.SOUTH);
        return PaneKit.pane(top, center);
    }

    private static MissionApi api(AppContext app, TakServerConnection c) {
        return new MissionApi(c.config(), portOf(app, c), app.self.uid(),
            sa.app.comms.HttpLogins.header(app.settings, "https://" + c.config().host()).orElse(null));
    }

    private static int portOf(AppContext app, TakServerConnection c) {
        return (int) app.settings.getLong("datasync.port." + c.config().label(), MissionApi.defaultPort(c.config()));
    }

    private static String key(Row r) {
        return r.server() + "\t" + r.feed().name();
    }

    private static java.util.Optional<TakServerConnection> server(AppContext app, Row r) {
        return java.util.Optional.ofNullable(app.comms.servers().get(r.server()));
    }

    private static java.util.Optional<Row> selected(JTable table, List<Row> shown) {
        int r = table.getSelectedRow();
        return r >= 0 && r < shown.size() ? java.util.Optional.of(shown.get(r)) : java.util.Optional.empty();
    }

    // Work that talks to a server.
    private interface Call {
        void run() throws java.io.IOException;
    }

    // Runs a server call off the event thread and reports how it went.
    private static void run(AppContext app, JLabel note, Call call, String done, Runnable after) {
        note.setText("Working...");
        Thread.ofVirtual().name("datasync").start(() -> {
            try {
                call.run();
                SwingUtilities.invokeLater(() -> {
                    note.setText(done);
                    after.run();
                });
            } catch (java.io.IOException | RuntimeException e) {
                SwingUtilities.invokeLater(() -> note.setText("Failed: " + e.getMessage()));
            }
        });
    }
}
