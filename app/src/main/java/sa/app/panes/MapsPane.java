package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JSlider;
import sa.app.AppContext;
import sa.app.dialogs.AddLayerDialog;
import sa.app.globe.GlobePane;
import sa.app.maps.MapCatalog;
import sa.app.maps.MapLayers;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Maps & Favorites: what each globe shows, and the catalogue to add from. */
public final class MapsPane {

    private MapsPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();
        MapLayers layers = app.layers;
        if (!layers.available()) {
            stack.add(new PaneKit.Section("Maps", PaneKit.row(PaneKit.hint("The globe did not start, so maps are off."))));
            return stack.scroller();
        }

        JPanel surfaceBody = PaneKit.column();
        JComboBox<String> surface = new JComboBox<>(new String[] {"Ellipsoid (no terrain)", "Cesium World Terrain"});
        surface.addActionListener(e -> {
            String id = surface.getSelectedIndex() == 0 ? "ellipsoid" : "ion-world-terrain";
            if (id.equals(layers.surface())) {
                return;
            }
            if (id.startsWith("ion") && app.settings.get(sa.app.Settings.ION_TOKEN, "").isBlank()) {
                app.notify("Cesium World Terrain needs a Cesium ion token in Settings.");
                surface.setSelectedIndex(0);
                return;
            }
            layers.setSurface(id);
        });
        surfaceBody.add(PaneKit.row(surface));
        stack.add(new PaneKit.Section("Surface", surfaceBody));

        JPanel list = PaneKit.column();
        stack.add(new PaneKit.Section("Layers", list));

        JPanel addBody = PaneKit.column();
        JComboBox<MapCatalog.Entry> catalog = new JComboBox<>(MapCatalog.ENTRIES.stream()
            .filter(e -> e.kind() != MapCatalog.Kind.SURFACE).toArray(MapCatalog.Entry[]::new));
        catalog.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
                super.getListCellRendererComponent(l, v, i, s, f);
                if (v instanceof MapCatalog.Entry e) {
                    boolean keyed = e.keySetting() != null && app.settings.get(e.keySetting(), "").isBlank();
                    setText(e.group() + ": " + e.name() + (keyed ? "  (needs key)" : ""));
                    setEnabled(!keyed);
                }
                return this;
            }
        });
        JButton add = PaneKit.command("Add", "add", () -> {
            MapCatalog.Entry e = (MapCatalog.Entry) catalog.getSelectedItem();
            if (e == null) {
                return;
            }
            if (layers.has(e.id())) {
                app.notify(e.name() + " is already on the map.");
            } else if (!layers.addCatalog(e.id())) {
                app.notify(e.name() + " needs a key: open Settings and add it.");
            }
        });
        JButton custom = PaneKit.command("Custom layer...", "cloud",
            () -> AddLayerDialog.show(stack, app));
        addBody.add(PaneKit.row(catalog));
        addBody.add(PaneKit.row(add, custom));
        addBody.add(PaneKit.hint("Google, Bing and Cesium ion layers use your own keys, set under Settings. "
            + "Live satellite layers refresh themselves."));
        stack.add(new PaneKit.Section("Add a map", addBody));

        Runnable refresh = () -> rebuild(list, app);
        layers.addListener(refresh);
        app.workspace.onChange(refresh);
        refresh.run();
        return stack.scroller();
    }

    private static void rebuild(JPanel list, AppContext app) {
        list.removeAll();
        List<MapLayers.Layer> all = app.layers.layers();
        List<GlobePane> globes = app.layers.globes();
        GlobePane active = app.activeGlobe();
        if (all.isEmpty()) {
            list.add(PaneKit.hint("No layers. Add one below."));
        }
        // top of the list draws on top
        for (int i = all.size() - 1; i >= 0; i--) {
            MapLayers.Layer l = all.get(i);
            JPanel row = new JPanel(new BorderLayout(4, 0));
            row.setOpaque(false);
            row.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.palette().line()));
            JLabel name = new JLabel(l.name(), Icons.get(l.isImagery() ? "layers" : "view_in_ar", 16), JLabel.LEFT);
            name.setFont(name.getFont().deriveFont(Font.BOLD));
            row.add(name, BorderLayout.NORTH);

            JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            controls.setOpaque(false);
            for (int g = 0; g < globes.size(); g++) {
                GlobePane globe = globes.get(g);
                JCheckBox on = new JCheckBox(Integer.toString(g + 1), app.layers.opacity(l, globe) > 0f);
                on.setToolTipText("Show on Globe " + (g + 1));
                on.addActionListener(e -> app.layers.setOpacity(l, globe, on.isSelected() ? 1f : 0f));
                controls.add(on);
            }
            if (active != null && l.isImagery()) {
                JSlider alpha = new JSlider(0, 100, Math.round(app.layers.opacity(l, active) * 100));
                alpha.setToolTipText("Opacity on the active globe");
                alpha.setPreferredSize(new java.awt.Dimension(90, 20));
                alpha.addChangeListener(e -> {
                    if (!alpha.getValueIsAdjusting()) {
                        app.layers.setOpacity(l, active, alpha.getValue() / 100f);
                    }
                });
                controls.add(alpha);
            }
            controls.add(iconButton("arrow_upward", "Draw above", () -> app.layers.move(l, +1)));
            controls.add(iconButton("arrow_downward", "Draw below", () -> app.layers.move(l, -1)));
            controls.add(iconButton("delete", "Remove", () -> app.layers.remove(l)));
            row.add(controls, BorderLayout.CENTER);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            list.add(row);
        }
        list.revalidate();
        list.repaint();
    }

    private static JButton iconButton(String icon, String tip, Runnable r) {
        JButton b = new JButton(Icons.get(icon, 16));
        b.setToolTipText(tip);
        b.putClientProperty(com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE,
            com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        b.addActionListener(e -> r.run());
        return b;
    }
}
