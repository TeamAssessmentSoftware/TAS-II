package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.globe.Symbols;
import sa.app.model.MapItem;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.core.coord.CoordFormat;
import sa.core.coord.CoordParser;
import sa.core.cot.Affiliation;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.geo.GeoPoint;

/** Point Dropper pane for dropping points by click or typed position. */
public final class PointDropperPane {

    private static final DateTimeFormatter NAME_TIME = DateTimeFormatter.ofPattern("dd.HHmmss", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private PointDropperPane() {
    }

    public static JComponent create(AppContext app) {
        Affiliation[] choice = {null};
        JTextField prefix = new JTextField(8);
        prefix.putClientProperty("JTextField.placeholderText", "Custom Prefix");
        JTextField index = new JTextField(5);
        index.putClientProperty("JTextField.placeholderText", "Index");
        JTextField increment = new JTextField(5);
        increment.putClientProperty("JTextField.placeholderText", "Increment");
        JButton clear = new JButton("Clear");
        clear.addActionListener(e -> {
            prefix.setText("");
            index.setText("");
            increment.setText("");
        });
        JComboBox<String> scheme = new JComboBox<>(new String[] {"CoT 2525C"});
        JComboBox<String> unitType = new JComboBox<>(new String[] {"Ground", "Air", "Sea Surface", "Subsurface", "Space"});

        DefaultTableModel recentModel = new DefaultTableModel(new String[] {"Icon", "Name", "Location"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }

            // Icon column shows the symbol.
            @Override
            public Class<?> getColumnClass(int c) {
                return c == 0 ? Icon.class : String.class;
            }
        };
        List<String> recentUids = new ArrayList<>();
        // Drops rows whose points have left the map.
        app.store.addListener((item, removed) -> {
            if (!removed) {
                return;
            }
            for (int r = recentUids.size() - 1; r >= 0; r--) {
                if (app.store.get(recentUids.get(r)).isEmpty()) {
                    recentUids.remove(r);
                    recentModel.removeRow(r);
                }
            }
        });
        JTable recent = new JTable(recentModel);
        recent.setFillsViewportHeight(true);

        // Names the next point by time stamp or by prefix and index.
        java.util.function.Function<Affiliation, String> nextName = a -> {
            String p = prefix.getText().trim();
            if (p.isEmpty()) {
                return letter(a) + "." + NAME_TIME.format(Instant.now());
            }
            int i = parse(index.getText(), 1);
            int step = parse(increment.getText(), 1);
            index.setText(Integer.toString(i + step));
            return p + "-" + i;
        };
        // Places a point and lists it under Recently Added.
        java.util.function.BiConsumer<Affiliation, GeoPoint> place = (a, p) -> {
            MapItem item = drop(app, a, nextName.apply(a), unitType.getSelectedIndex(), p);
            recentUids.add(0, item.uid());
            recentModel.insertRow(0, new Object[] {new Swatch(a, 14), item.title(), CoordFormat.MGRS.format(p)});
        };

        ButtonGroup group = new ButtonGroup();
        Affiliation[] order = {Affiliation.UNKNOWN, Affiliation.FRIEND, Affiliation.NEUTRAL, Affiliation.HOSTILE};
        JPanel palette = new JPanel(new GridLayout(1, 5, 4, 0));
        palette.setOpaque(false);
        // Keeps the globe armed while an icon is selected.
        Runnable[] arm = new Runnable[1];
        arm[0] = () -> {
            GlobePane g = app.activeGlobe();
            if (g == null || choice[0] == null) {
                return;
            }
            g.armPick("Click the globe to drop a " + label(choice[0]).toLowerCase(Locale.ROOT)
                + " point. Esc to stop.", p -> {
                    place.accept(choice[0], p);
                    arm[0].run();
                });
        };
        for (Affiliation a : order) {
            JToggleButton b = new JToggleButton(new Swatch(a, 26));
            b.setToolTipText(label(a));
            b.addActionListener(e -> {
                if (choice[0] == a) {
                    choice[0] = null;
                    group.clearSelection();
                    if (app.activeGlobe() != null) {
                        app.activeGlobe().cancelInteraction();
                    }
                } else {
                    choice[0] = a;
                    arm[0].run();
                }
            });
            group.add(b);
            palette.add(b);
        }
        JButton search = new JButton(Icons.get("search", 22));
        search.setToolTipText("Search all 2525 symbols. " + PaneKit.LATER);
        search.setEnabled(false);
        palette.add(search);

        JPanel addBody = PaneKit.column();
        addBody.add(PaneKit.hint("Select an icon to activate globe selection for dropping point(s). Deselect the "
            + "icon or use ESC to cancel. You may also enter a location below instead of clicking on the globe."));
        addBody.add(PaneKit.stretch(new JComponent[] {scheme}));
        addBody.add(PaneKit.stretch(new JComponent[] {prefix, index, increment}, clear));
        addBody.add(PaneKit.row(palette));
        addBody.add(PaneKit.stretch(new JLabel("Unit type"), new JComponent[] {unitType}));

        JTextField where = new JTextField(22);
        where.putClientProperty("JTextField.placeholderText", "Enter Location Here");
        JLabel error = new JLabel(" ");
        error.setForeground(sa.app.ui.Theme.palette().alert());
        JButton ok = new JButton("OK");
        ok.addActionListener(e -> {
            try {
                Affiliation a = choice[0] != null ? choice[0] : Affiliation.UNKNOWN;
                place.accept(a, CoordParser.parse(where.getText()));
                where.setText("");
                error.setText(" ");
            } catch (IllegalArgumentException ex) {
                error.setText("Cannot read that position.");
            }
        });
        where.addActionListener(e -> ok.doClick());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> where.setText(""));
        JPanel locBody = PaneKit.column();
        JLabel help = new JLabel(Icons.get("help", 16));
        help.setToolTipText("Examples: 38.8895 -77.0353 | 38 53.37N 77 2.12W | 18S UJ 23487 06483");
        JLabel formats = new JLabel("Location may be formatted as decimal degrees, DM, DMS, or MGRS.");
        formats.setForeground(sa.app.ui.Theme.palette().textDim());
        formats.setFont(formats.getFont().deriveFont(sa.app.ui.Theme.size(11f)));
        locBody.add(PaneKit.stretch(new JComponent[] {formats}, help));
        locBody.add(PaneKit.stretch(new JComponent[] {where}));
        locBody.add(PaneKit.trailing(error, ok, cancel));

        JButton importPoints = new JButton("Import Points");
        importPoints.setEnabled(false);
        importPoints.setToolTipText("Import points from CSV. " + PaneKit.LATER);
        JPanel recentBody = new JPanel(new BorderLayout(0, 4));
        recentBody.setOpaque(false);
        recentBody.add(PaneKit.row(importPoints), BorderLayout.NORTH);
        JScrollPane recentScroll = new JScrollPane(recent);
        recentScroll.setPreferredSize(new java.awt.Dimension(200, 200));
        recentBody.add(recentScroll, BorderLayout.CENTER);
        recent.getSelectionModel().addListSelectionListener(e -> {
            int r = recent.getSelectedRow();
            if (!e.getValueIsAdjusting() && r >= 0 && r < recentUids.size()) {
                app.store.select(recentUids.get(r));
            }
        });

        PaneKit.Stack stack = new PaneKit.Stack();
        stack.add(new PaneKit.Section("Add Points", addBody));
        stack.add(new PaneKit.Section("Location", locBody));
        stack.add(new PaneKit.Section("Recently Added", recentBody));

        // Closing the pane stops dropping.
        app.docks.addListener((id, open) -> {
            if ("pointdropper".equals(id) && !open) {
                choice[0] = null;
                group.clearSelection();
                if (app.activeGlobe() != null) {
                    app.activeGlobe().cancelInteraction();
                }
            }
        });
        return stack.scroller();
    }

    /** Places a point on the map without sending it. */
    public static MapItem drop(AppContext app, Affiliation a, String name, int unitType, GeoPoint p) {
        String dimension = switch (unitType) {
            case 1 -> "A";
            case 2 -> "S";
            case 3 -> "U";
            case 4 -> "P";
            default -> "G";
        };
        Instant now = Instant.now();
        CotEvent e = CotBuilders.marker(UUID.randomUUID().toString(), "a-" + a.code() + "-" + dimension, name,
            p.latitude(), p.longitude(), "", app.comms.identity(), now);
        MapItem item = MapItem.from(e, MapItem.Origin.MINE);
        app.store.put(item);
        return item;
    }

    /** Drops a ground point with a TAK-style name. */
    public static void drop(AppContext app, Affiliation a, String unusedPrefix, GeoPoint p) {
        drop(app, a, letter(a) + "." + NAME_TIME.format(Instant.now()), 0, p);
    }

    private static int parse(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String letter(Affiliation a) {
        return switch (a) {
            case HOSTILE -> "R";
            case FRIEND -> "F";
            case NEUTRAL -> "N";
            default -> "U";
        };
    }

    private static String label(Affiliation a) {
        return switch (a) {
            case HOSTILE -> "Hostile";
            case FRIEND -> "Friendly";
            case NEUTRAL -> "Neutral";
            default -> "Unknown";
        };
    }

    // Affiliation frame icon for a palette button.
    private record Swatch(Affiliation a, int size) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Symbols.frame(g, a, x + getIconWidth() / 2, y + getIconHeight() / 2, size);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return size + 8;
        }

        @Override
        public int getIconHeight() {
            return size + 6;
        }
    }
}
