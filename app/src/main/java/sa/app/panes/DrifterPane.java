package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.model.Drifters;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.TakRoutes;

/** The Drifter pane, which sets markers moving on a heading or along a route and plays, pauses or resets them. */
public final class DrifterPane {

    private static final String[] COLUMNS = {"Name", "Movement", "Speed", "State"};

    /** A route offered in the drifter setup. */
    private record RouteChoice(String uid, String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    private DrifterPane() {
    }

    public static JComponent create(AppContext app) {
        Drifters drifters = app.drifters;
        AtomicReference<List<Drifters.Drifter>> rows = new AtomicReference<>(drifters.all());
        AbstractTableModel model = new AbstractTableModel() {
            @Override
            public int getRowCount() {
                return rows.get().size();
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
                Drifters.Drifter d = rows.get().get(r);
                return switch (c) {
                    case 0 -> app.store.get(d.uid()).map(MapItem::title).orElse(d.uid());
                    case 1 -> drifters.movement(d);
                    case 2 -> String.format(Locale.ROOT, "%.1f %s", d.setup().speed(), d.setup().unit());
                    default -> state(d);
                };
            }
        };
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        Runnable refresh = () -> {
            int selected = table.getSelectedRow();
            rows.set(drifters.all());
            model.fireTableDataChanged();
            if (selected >= 0 && selected < rows.get().size()) {
                table.setRowSelectionInterval(selected, selected);
            }
        };
        drifters.addListener(() -> SwingUtilities.invokeLater(refresh));
        // Counts down the start delays shown in the State column.
        new Timer(1000, e -> {
            if (rows.get().stream().anyMatch(d -> d.state() == Drifters.State.WAITING)) {
                model.fireTableRowsUpdated(0, Math.max(0, rows.get().size() - 1));
            }
        }).start();

        JButton add = PaneKit.command("Add", "add", () -> {
            GlobePane g = app.activeGlobe();
            if (g == null) {
                return;
            }
            g.armPickItem("Click the marker to set drifting", item -> {
                if (item.shape().isPresent() || item.uid().equals(app.self.uid())) {
                    app.notify("Drifter moves markers; pick a marker, not a shape, route or yourself");
                    return;
                }
                setUp(app, table, item, drifters.get(item.uid()).map(Drifters.Drifter::setup).orElse(null));
            });
        });
        JButton edit = PaneKit.command("Edit", "edit", () -> selected(table, rows.get())
            .ifPresent(d -> app.store.get(d.uid()).ifPresent(item -> setUp(app, table, item, d.setup()))));
        JButton play = PaneKit.command("Play/Pause", "play_pause", () -> selected(table, rows.get()).ifPresent(d -> {
            if (d.state() == Drifters.State.PAUSED) {
                drifters.resume(d.uid(), Instant.now());
            } else {
                drifters.pause(d.uid());
            }
        }));
        JButton reset = PaneKit.command("Reset", "restart_alt", () -> selected(table, rows.get())
            .ifPresent(d -> drifters.reset(d.uid(), Instant.now())));
        JButton delete = PaneKit.command("Delete", "delete", () -> selected(table, rows.get())
            .ifPresent(d -> drifters.remove(d.uid())));
        JButton advance = PaneKit.command("Advance", "fast_forward", () -> {
            String text = JOptionPane.showInputDialog(table, "Move every running drifter ahead by how many minutes?",
                "10");
            if (text == null || text.isBlank()) {
                return;
            }
            try {
                double minutes = Double.parseDouble(text.trim());
                if (minutes > 0) {
                    drifters.advance(Duration.ofMillis(Math.round(minutes * 60_000)), Instant.now());
                }
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(table, "Enter a number of minutes.", "Drifter",
                    JOptionPane.WARNING_MESSAGE);
            }
        });

        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        JPanel buttons = PaneKit.column();
        buttons.add(PaneKit.row(add, edit, play));
        buttons.add(PaneKit.row(reset, delete, advance));
        page.add(buttons, BorderLayout.NORTH);
        page.add(new JScrollPane(table), BorderLayout.CENTER);
        page.add(PaneKit.hint("Drifter moves a marker on a heading or along a route at a set speed, to estimate where"
            + " something without GPS is now. A new report from the network moves it back to the reported place."),
            BorderLayout.SOUTH);
        return page;
    }

    // Asks how an item should drift and sets it going.
    private static void setUp(AppContext app, Component parent, MapItem item, Drifters.Setup current) {
        List<RouteChoice> routes = app.store.all().stream().filter(i -> TakRoutes.isRoute(i.lastEvent()))
            .map(i -> new RouteChoice(i.uid(), i.title())).toList();
        double course = item.lastEvent() == null ? 0 : item.lastEvent().detailChild("track")
            .map(t -> t.attr("course")).map(DrifterPane::number).orElse(0.0);
        JRadioButton keepHeading = new JRadioButton("Keep heading", current == null || current.routeUid() == null);
        JRadioButton followRoute = new JRadioButton("Follow route", current != null && current.routeUid() != null);
        ButtonGroup how = new ButtonGroup();
        how.add(keepHeading);
        how.add(followRoute);
        followRoute.setEnabled(!routes.isEmpty());
        JSpinner heading = new JSpinner(new SpinnerNumberModel(current == null ? course : current.heading(), 0, 359.9, 1));
        JComboBox<RouteChoice> route = new JComboBox<>(routes.toArray(new RouteChoice[0]));
        if (current != null && current.routeUid() != null) {
            routes.stream().filter(r -> r.uid().equals(current.routeUid())).findFirst().ifPresent(route::setSelectedItem);
        }
        JSpinner speed = new JSpinner(new SpinnerNumberModel(current == null ? 10 : current.speed(), 0, 100_000, 1));
        JComboBox<Drifters.Unit> unit = new JComboBox<>(Drifters.Unit.values());
        unit.setSelectedItem(current == null ? Drifters.Unit.KMH : current.unit());
        JSpinner delay = new JSpinner(new SpinnerNumberModel(current == null ? 0 : current.delaySeconds(), 0, 86_400, 1));

        JPanel form = new JPanel(new GridBagLayout());
        int r = 0;
        r = row(form, r, keepHeading, heading);
        r = row(form, r, followRoute, route);
        r = row(form, r, new JLabel("Speed"), PaneKit.row(speed, unit));
        row(form, r, new JLabel("Delay (s)"), delay);
        if (JOptionPane.showConfirmDialog(parent, form, "Drifter: " + item.title(), JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        RouteChoice chosen = (RouteChoice) route.getSelectedItem();
        String routeUid = followRoute.isSelected() && chosen != null ? chosen.uid() : null;
        app.drifters.set(item.uid(), new Drifters.Setup(((Number) speed.getValue()).doubleValue(),
            (Drifters.Unit) unit.getSelectedItem(), ((Number) heading.getValue()).doubleValue(), routeUid,
            ((Number) delay.getValue()).intValue()), Instant.now());
        app.docks.setOpen("drifter", true);
    }

    private static String state(Drifters.Drifter d) {
        return switch (d.state()) {
            case WAITING -> "Starts in " + Math.max(0, Duration.between(Instant.now(), d.startAt()).toSeconds()) + " s";
            case MOVING -> "Active";
            case PAUSED -> "Paused";
            case STOPPED -> "Stopped";
        };
    }

    private static int row(JPanel form, int r, JComponent label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.insets = new Insets(3, 0, 3, 8);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        form.add(label, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        form.add(field, c);
        return r + 1;
    }

    private static Double number(String s) {
        try {
            return Double.parseDouble(s);
        } catch (RuntimeException e) {
            return 0.0;
        }
    }

    private static Optional<Drifters.Drifter> selected(JTable table, List<Drifters.Drifter> rows) {
        int r = table.getSelectedRow();
        return r < 0 || r >= rows.size() ? Optional.empty() : Optional.of(rows.get(r));
    }
}
