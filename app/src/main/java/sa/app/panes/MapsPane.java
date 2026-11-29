package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSlider;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import sa.app.AppContext;
import sa.app.dialogs.AddLayerDialog;
import sa.app.globe.GlobePane;
import sa.app.globe.Widgets;
import sa.app.maps.MapCatalog;
import sa.app.maps.MapLayers;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Maps pane with the layer filter, layer stack and map sections. */
public final class MapsPane {

    private static final String FAVORITES = "maps.favorites";
    private static final String OLD_FAVORITES = "maps.favourites";
    private static final Color ONLINE = new Color(0x3CE63C);

    private MapsPane() {
    }

    public static JComponent create(AppContext app) {
        MapLayers layers = app.layers;
        String[] selected = {null};
        JTextField filter = new JTextField(14);
        filter.putClientProperty("JTextField.placeholderText", "Enter search query...");
        JLabel filterState = new JLabel("Layer Search Filter not active", Icons.get("filter_list", 14,
            Theme.palette().textDim()), JLabel.LEFT);
        filterState.setForeground(Theme.palette().textDim());

        JPanel list = PaneKit.column();
        Runnable[] refresh = new Runnable[1];

        JButton add = PaneKit.tool("add", "Add", "Add a layer", null);
        add.setEnabled(layers.available());
        add.addActionListener(e -> addMenu(app, add).show(add, 0, add.getHeight()));
        JButton delete = PaneKit.tool("remove", "Delete", "Remove the selected layer", () -> {
            if (selected[0] != null) {
                layers.layer(selected[0]).ifPresent(layers::remove);
                selected[0] = null;
            }
        });
        JButton goTo = PaneKit.tool("travel_explore", "Go To", "Fly to the selected layer", () -> {
            Optional<double[]> box = Optional.ofNullable(selected[0]).flatMap(layers::layer)
                .flatMap(MapLayers.Layer::bounds);
            if (box.isPresent() && app.activeGlobe() != null) {
                app.activeGlobe().flyToArea(box.get());
            } else if (selected[0] != null) {
                app.notify("That layer covers the whole world, so there is no one place to go to");
            }
        });
        JButton props = PaneKit.tool("settings", "Properties", "Opacity of the selected layer in the focused workspace",
            () -> Optional.ofNullable(selected[0]).flatMap(layers::layer).ifPresent(l -> opacity(app, l, delete)));
        JButton clear = new JButton("Clear");
        clear.addActionListener(e -> filter.setText(""));

        JPanel top = PaneKit.column();
        top.add(PaneKit.toolbar(add, delete, goTo, props));
        top.add(PaneKit.row(new JLabel("Layer Filter:"), filter, clear));
        top.add(PaneKit.row(filterState));

        refresh[0] = () -> {
            list.removeAll();
            String q = filter.getText().trim().toLowerCase(Locale.ROOT);
            filterState.setText(q.isEmpty() ? "Layer Search Filter not active" : "Layer Search Filter active");
            Set<String> favs = favorites(app);
            GlobePane g = app.activeGlobe();

            JPanel favBody = PaneKit.column();
            // One section per catalog group, in first-seen order.
            java.util.Map<String, JPanel> imageryGroups = new java.util.LinkedHashMap<>();
            JPanel imageryBody = PaneKit.column();
            imageryGroups.put("Imagery", imageryBody);
            JPanel elevationBody = PaneKit.column();
            JPanel modelBody = PaneKit.column();
            int regionalHidden = 0;
            for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
                if (!q.isEmpty() && !e.name().toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                // Regional maps only show while searching.
                if (e.regional() && q.isEmpty()) {
                    regionalHidden++;
                    continue;
                }
                JComponent row = layerRow(app, e.id(), e.name(), e.keySetting(), g, favs, selected, refresh[0]);
                JPanel target = switch (e.kind()) {
                    case IMAGERY -> imageryGroups.computeIfAbsent(e.group(), k -> PaneKit.column());
                    case SURFACE -> elevationBody;
                    case MODELS -> modelBody;
                };
                target.add(row);
                if (favs.contains(e.id())) {
                    favBody.add(layerRow(app, e.id(), e.name(), e.keySetting(), g, favs, selected, refresh[0]));
                }
            }
            for (MapLayers.Layer l : layers.layers()) {
                if (l.key().startsWith("custom") && (q.isEmpty() || l.name().toLowerCase(Locale.ROOT).contains(q))) {
                    (l.isImagery() ? imageryBody : modelBody).add(
                        layerRow(app, l.key(), l.name(), null, g, favs, selected, refresh[0]));
                }
            }
            JCheckBox ellipsoid = new JCheckBox("Ellipsoid (no terrain)", "ellipsoid".equals(layers.surface()));
            ellipsoid.addActionListener(ev -> layers.setSurface("ellipsoid"));
            elevationBody.add(ellipsoid, 0);

            JPanel widgets = PaneKit.column();
            for (Widgets.Widget w : Widgets.Widget.values()) {
                JCheckBox c = new JCheckBox(w.label(), Widgets.on(w));
                c.addActionListener(ev -> Widgets.set(w, c.isSelected()));
                widgets.add(c);
            }
            if (favBody.getComponentCount() == 0) {
                favBody.add(PaneKit.hint("Star a layer to keep it here."));
            }
            list.add(stackSection(app, g, selected, refresh[0]));
            list.add(section("Favorite Layers", favBody));
            for (var grp : imageryGroups.entrySet()) {
                if (grp.getValue().getComponentCount() == 0) {
                    continue;
                }
                String title = switch (grp.getKey()) {
                    case "Imagery" -> "Imagery Layers";
                    case "Regional" -> "Regional Layers (OpenStreetMap Editor Layer Index)";
                    default -> grp.getKey() + " Layers";
                };
                list.add(section(title, grp.getValue()));
            }
            if (regionalHidden > 0) {
                list.add(PaneKit.row(PaneKit.hint("Type in Layer Filter to search " + regionalHidden
                    + " regional layers.")));
            }
            list.add(section("Elevation Models", elevationBody));
            list.add(section("Models", modelBody));
            list.add(section("Extra Tools", PaneKit.row(PaneKit.command("Custom layer...", "cloud",
                () -> AddLayerDialog.show(list, app)))));
            list.add(section("Map Widgets", widgets));
            list.revalidate();
            list.repaint();
        };

        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refresh[0].run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refresh[0].run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refresh[0].run();
            }
        });
        layers.addListener(refresh[0]);
        app.workspace.onChange(refresh[0]);
        refresh[0].run();

        PaneKit.Stack stack = new PaneKit.Stack();
        stack.add(list);
        JCheckBox online = new JCheckBox("Connect to Imagery and Elevation Servers", true);
        online.setEnabled(false);
        online.setToolTipText("Working offline from cached tiles only. " + PaneKit.LATER);
        online.setFont(online.getFont().deriveFont(Font.BOLD));
        JPanel body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        body.add(stack.scroller(), BorderLayout.CENTER);
        body.add(online, BorderLayout.SOUTH);
        if (!layers.available()) {
            body.add(PaneKit.hint("The globe did not start, so maps are off."), BorderLayout.NORTH);
        }
        return PaneKit.pane(top, body);
    }

    private static JComponent section(String name, JComponent body) {
        return new PaneKit.Section(name, body);
    }

    // One layer row with its show box, name and favorite star.
    private static JComponent layerRow(AppContext app, String key, String name, String keySetting, GlobePane g,
                                       Set<String> favs, String[] selected, Runnable refresh) {
        MapLayers layers = app.layers;
        boolean needsKey = keySetting != null && app.settings.key(keySetting).isBlank();
        Optional<MapLayers.Layer> present = layers.layer(key);
        boolean shown = present.isPresent() && g != null && g.view() != null && layers.opacity(present.get(), g) > 0f;
        if (MapCatalog.ENTRIES.stream().anyMatch(e -> e.id().equals(key) && e.kind() == MapCatalog.Kind.SURFACE)) {
            shown = key.equals(layers.surface());
        }
        JPanel row = new JPanel(new BorderLayout(4, 0));
        row.setOpaque(key.equals(selected[0]));
        row.setBackground(Theme.palette().line());
        JCheckBox box = new JCheckBox();
        box.setSelected(shown);
        box.setEnabled(!needsKey && layers.available());
        box.addActionListener(e -> {
            if (box.isSelected()) {
                if (present.isEmpty()) {
                    layers.addCatalog(key);
                } else if (g != null) {
                    layers.setOpacity(present.get(), g, 1f);
                }
            } else if (present.isPresent() && g != null) {
                layers.setOpacity(present.get(), g, 0f);
            } else if (key.equals(layers.surface())) {
                layers.setSurface("ellipsoid");
            }
        });
        JLabel label = new JLabel(name + (needsKey ? "  (needs key)" : ""), Icons.get("public", 14), JLabel.LEFT);
        label.setForeground(needsKey ? Theme.palette().textDim() : ONLINE);
        label.setFont(label.getFont().deriveFont(Font.BOLD));
        label.setToolTipText(needsKey ? "Set your key under Settings ▸ Map Service Keys" : name);
        label.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        label.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                selected[0] = key;
                refresh.run();
            }
        });
        boolean fav = favs.contains(key);
        JLabel star = new JLabel(Icons.get(fav ? "star" : "star", 14, fav ? Theme.palette().accentBold() : Theme.palette().line()));
        star.setToolTipText(fav ? "Remove from favorites" : "Add to favorites");
        star.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        star.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                Set<String> f = favorites(app);
                if (!f.remove(key)) {
                    f.add(key);
                }
                app.settings.set(FAVORITES, String.join(",", f));
                refresh.run();
            }
        });
        row.add(box, BorderLayout.WEST);
        row.add(label, BorderLayout.CENTER);
        row.add(star, BorderLayout.EAST);
        row.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 4));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        return row;
    }

    private static Set<String> favorites(AppContext app) {
        // Settings from 0.1.0 keep the list under the older spelling of the key.
        String raw = app.settings.get(FAVORITES, app.settings.get(OLD_FAVORITES, ""));
        Set<String> out = new LinkedHashSet<>();
        Arrays.stream(raw.split(",")).filter(s -> !s.isBlank()).forEach(out::add);
        return out;
    }

    private static JPopupMenu addMenu(AppContext app, Component parent) {
        JPopupMenu m = new JPopupMenu();
        for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
            boolean needsKey = e.keySetting() != null && app.settings.key(e.keySetting()).isBlank();
            JMenuItem item = new JMenuItem(e.group() + ": " + e.name() + (needsKey ? " (needs key)" : ""));
            item.setEnabled(!needsKey && !app.layers.has(e.id()));
            item.addActionListener(a -> app.layers.addCatalog(e.id()));
            m.add(item);
        }
        m.addSeparator();
        JMenuItem custom = new JMenuItem("Custom layer: XYZ, WMS, WMTS, TMS or 3D Tiles...");
        custom.addActionListener(a -> AddLayerDialog.show(parent, app));
        m.add(custom);
        return m;
    }

    private static void opacity(AppContext app, MapLayers.Layer l, Component near) {
        GlobePane g = app.activeGlobe();
        if (g == null || g.view() == null) {
            return;
        }
        JSlider s = new JSlider(0, 100, Math.round(app.layers.opacity(l, g) * 100));
        s.addChangeListener(e -> app.layers.setOpacity(l, g, s.getValue() / 100f));
        JPopupMenu m = new JPopupMenu();
        m.add(new JLabel("  " + l.name() + " opacity  "));
        m.add(s);
        m.show(near, 0, near.getHeight());
    }


    /** Layer Stack section listing the drawn imagery, top layer first. */
    private static JComponent stackSection(AppContext app, GlobePane g, String[] selected, Runnable refresh) {
        MapLayers layers = app.layers;
        JPanel body = PaneKit.column();
        java.util.List<MapLayers.Layer> stack = layers.imageryStack();
        if (stack.isEmpty()) {
            body.add(PaneKit.row(PaneKit.hint("Tick imagery below to stack it here.")));
        }
        for (int i = stack.size() - 1; i >= 0; i--) {
            MapLayers.Layer l = stack.get(i);
            float alpha = g == null || g.view() == null ? 1f : layers.opacity(l, g);
            JCheckBox eye = new JCheckBox();
            eye.setSelected(alpha > 0f);
            eye.setToolTipText("Show or hide on the focused workspace");
            eye.addActionListener(e -> {
                if (g != null && g.view() != null) {
                    layers.setOpacity(l, g, eye.isSelected() ? 1f : 0f);
                }
            });
            JLabel name = new JLabel(l.name() + (alpha > 0f && alpha < 1f ? "  " + Math.round(alpha * 100) + "%" : ""));
            name.setForeground(alpha > 0f ? ONLINE : Theme.palette().textDim());
            name.setToolTipText("Select for Delete, Go To and Properties");
            name.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            name.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    selected[0] = l.key();
                    refresh.run();
                }
            });
            JButton up = PaneKit.tool("keyboard_arrow_up", null, "Move up the stack", () -> layers.restack(l, 1));
            JButton down = PaneKit.tool("keyboard_arrow_down", null, "Move down the stack", () -> layers.restack(l, -1));
            up.setEnabled(i < stack.size() - 1);
            down.setEnabled(i > 0);
            JPanel row = PaneKit.stretch(eye, new JComponent[] {name}, up, down);
            row.setOpaque(l.key().equals(selected[0]));
            row.setBackground(Theme.palette().line());
            body.add(row);
        }
        if (stack.size() > 1) {
            body.add(PaneKit.row(PaneKit.command("Cycle", "sync", layers::cycle)));
        }
        return section("Layer Stack", body);
    }
}
