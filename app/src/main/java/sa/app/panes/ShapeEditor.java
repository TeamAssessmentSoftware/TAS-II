package sa.app.panes;

import java.awt.Color;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.time.Instant;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import sa.app.AppContext;
import sa.app.globe.ItemGraphics;
import sa.app.model.MapItem;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.TakGraphics;
import sa.core.cot.XmlElement;

/** Edits the selected shape's name, line color, line width and fill opacity. */
final class ShapeEditor {

    private final AppContext app;
    private final JPanel panel = new JPanel(new GridBagLayout());
    private final JTextField name = new JTextField(14);
    private final JButton color = new JButton(" ");
    private final JSpinner width = new JSpinner(new SpinnerNumberModel(3.0, 1.0, 10.0, 0.5));
    private final JSlider opacity = new JSlider(0, 100, 25);
    private final JLabel opacityLabel = new JLabel("Fill Opacity");
    private String uid;
    private boolean loading;

    ShapeEditor(AppContext app) {
        this.app = app;
        panel.setOpaque(false);
        int r = 0;
        r = row(r, new JLabel("Name"), name);
        r = row(r, new JLabel("Line Color"), color);
        r = row(r, new JLabel("Line Width"), width);
        row(r, opacityLabel, opacity);
        opacity.setOpaque(false);
        name.addActionListener(e -> apply());
        name.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                apply();
            }
        });
        color.addActionListener(e -> {
            Color picked = JColorChooser.showDialog(panel, "Line Color", color.getBackground());
            if (picked != null) {
                color.setBackground(picked);
                apply();
            }
        });
        width.addChangeListener(e -> apply());
        opacity.addChangeListener(e -> {
            if (!opacity.getValueIsAdjusting()) {
                apply();
            }
        });
    }

    JComponent component() {
        return panel;
    }

    /** Whether the editor handles an item, which is any shape except a range fan. */
    static boolean handles(MapItem item) {
        return item != null && item.shape().isPresent()
            && item.shape().get().kind() != TakGraphics.ShapeKind.RANGE_FAN;
    }

    /** Shows a shape's style, keeping what is being typed while the same shape stays selected. */
    void show(MapItem item) {
        TakGraphics.Shape s = item.shape().orElseThrow();
        loading = true;
        try {
            if (!item.uid().equals(uid)) {
                uid = item.uid();
                name.setText(item.title());
            }
            color.setBackground(new Color(s.strokeArgb(), true));
            width.setValue((double) s.strokeWeight());
            boolean fillable = s.closed();
            opacity.setVisible(fillable);
            opacityLabel.setVisible(fillable);
            if (s.fillArgb() != null) {
                opacity.setValue(Math.round(((s.fillArgb() >>> 24) & 0xFF) * 100 / 255f));
            }
        } finally {
            loading = false;
        }
    }

    // Writes the fields back to the shape on the map.
    private void apply() {
        if (loading || uid == null) {
            return;
        }
        MapItem item = app.store.get(uid).orElse(null);
        if (!handles(item)) {
            return;
        }
        TakGraphics.Shape s = item.shape().get();
        int stroke = color.getBackground().getRGB() | 0xFF000000;
        Integer fill = null;
        if (s.closed()) {
            int base = s.fillArgb() == null ? stroke : s.fillArgb();
            fill = (Math.round(opacity.getValue() * 255 / 100f) << 24) | (base & 0xFFFFFF);
        }
        TakGraphics.Shape next = new TakGraphics.Shape(s.kind(), s.center(), s.lines(), s.rings(), stroke,
            ((Number) width.getValue()).floatValue(), s.strokeStyle(), fill, s.labelsOn());
        String title = name.getText().isBlank() ? item.title() : name.getText().trim();
        CotEvent e = CotBuilders.shape(uid, next, title, app.comms.identity(), Instant.now());
        if (ItemGraphics.isBullseye(item)) {
            e = e.withDetail(e.detail().withChild(XmlElement.of(ItemGraphics.BULLSEYE_TAG, java.util.Map.of())));
        }
        if (!e.equals(item.lastEvent())) {
            app.store.put(MapItem.from(e, MapItem.Origin.MINE));
        }
    }

    private int row(int r, JLabel label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.insets = new Insets(2, 0, 2, 6);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        panel.add(label, c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        panel.add(field, c);
        return r + 1;
    }
}
