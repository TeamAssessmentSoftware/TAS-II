package sa.app.panes;

import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.Instant;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.core.coord.CoordFormat;
import sa.core.coord.CoordParser;
import sa.core.cot.CotEvent;
import sa.core.cot.RangeFans;
import sa.core.geo.GeoPoint;

/** Edits the selected range fan's name, place, direction, spread, rings and lines. */
final class RangeFanEditor {

    private final AppContext app;
    private final JPanel panel = new JPanel(new GridBagLayout());
    private final JTextField name = new JTextField(14);
    private final JTextField location = new JTextField(14);
    private final JSpinner orientation = spinner(0, 0, 359.9, 1);
    private final JSpinner sweep = spinner(360, 1, 360, 5);
    private final JSpinner min = spinner(100, 0, 1_000_000, 50);
    private final JSpinner max = spinner(500, 1, 1_000_000, 50);
    private final JSpinner interval = spinner(100, 1, 1_000_000, 50);
    private final JCheckBox edges = new JCheckBox("Show Edge Lines");
    private final JCheckBox orientationLine = new JCheckBox("Show Orientation Line");
    private final JCheckBox values = new JCheckBox("Show Range Values");
    private final JLabel problem = new JLabel(" ");
    private String uid;
    private boolean loading;

    RangeFanEditor(AppContext app) {
        this.app = app;
        panel.setOpaque(false);
        int r = 0;
        r = row(r, "Name", name);
        r = row(r, "Location", location);
        r = row(r, "Orientation (°T)", orientation);
        r = row(r, "Spread (°)", sweep);
        r = row(r, "Min Distance (m)", min);
        r = row(r, "Max Distance (m)", max);
        r = row(r, "Interval (m)", interval);
        for (JCheckBox box : new JCheckBox[] {edges, orientationLine, values}) {
            box.setOpaque(false);
            box.addActionListener(e -> apply());
            r = row(r, null, box);
        }
        problem.setForeground(new Color(0xFF6B6B));
        row(r, null, problem);
        name.addActionListener(e -> apply());
        location.addActionListener(e -> apply());
        for (JTextField f : new JTextField[] {name, location}) {
            f.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override
                public void focusLost(java.awt.event.FocusEvent e) {
                    apply();
                }
            });
        }
        for (JSpinner s : new JSpinner[] {orientation, sweep, min, max, interval}) {
            s.addChangeListener(e -> apply());
        }
    }

    JComponent component() {
        return panel;
    }

    /** Shows a fan's settings, keeping what is being typed when the same fan only moved. */
    void show(MapItem item) {
        RangeFans.Fan f = RangeFans.read(item.lastEvent()).orElse(null);
        if (f == null) {
            uid = null;
            return;
        }
        loading = true;
        try {
            if (!item.uid().equals(uid)) {
                uid = item.uid();
                name.setText(item.title());
                orientation.setValue(f.orientation());
                sweep.setValue(f.sweep());
                min.setValue(f.minMeters());
                max.setValue(f.maxMeters());
                interval.setValue(f.intervalMeters());
                edges.setSelected(f.edges());
                orientationLine.setSelected(f.orientationLine());
                values.setSelected(f.rangeValues());
                problem.setText(" ");
            }
            if (!location.isFocusOwner()) {
                location.setText(CoordFormat.MGRS.format(item.position()));
            }
        } finally {
            loading = false;
        }
    }

    // Writes the fields back to the fan on the map, or says what is wrong with them.
    private void apply() {
        if (loading || uid == null) {
            return;
        }
        MapItem item = app.store.get(uid).orElse(null);
        if (item == null || !RangeFans.isFan(item.lastEvent())) {
            return;
        }
        try {
            GeoPoint at = location.getText().isBlank() ? item.position() : CoordParser.parse(location.getText());
            RangeFans.Fan f = new RangeFans.Fan(number(orientation), number(sweep), number(min), number(max),
                number(interval), edges.isSelected(), orientationLine.isSelected(), values.isSelected());
            String title = name.getText().isBlank() ? item.title() : name.getText().trim();
            int argb = item.lastEvent().detailChild("strokeColor").map(c -> c.attr("value"))
                .map(v -> (int) Long.parseLong(v)).orElse(Color.WHITE.getRGB());
            CotEvent e = RangeFans.event(uid, title, GeoPoint.of(at.latitude(), at.longitude()), f, argb,
                app.comms.identity(), Instant.now());
            problem.setText(" ");
            if (!e.equals(item.lastEvent())) {
                app.store.put(MapItem.from(e, MapItem.Origin.MINE));
            }
        } catch (IllegalArgumentException ex) {
            problem.setText(ex.getMessage() == null ? "Cannot read that value" : ex.getMessage());
        }
    }

    private int row(int r, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.insets = new Insets(2, 0, 2, 6);
        c.anchor = GridBagConstraints.WEST;
        if (label != null) {
            c.gridx = 0;
            panel.add(new JLabel(label), c);
            c.gridx = 1;
        } else {
            c.gridx = 0;
            c.gridwidth = 2;
        }
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        panel.add(field, c);
        return r + 1;
    }

    private static JSpinner spinner(double value, double low, double high, double step) {
        JSpinner s = new JSpinner(new SpinnerNumberModel(value, low, high, step));
        s.setEditor(new JSpinner.NumberEditor(s, "0.###"));
        return s;
    }

    private static double number(JSpinner s) {
        return ((Number) s.getValue()).doubleValue();
    }
}
