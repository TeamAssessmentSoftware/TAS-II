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
import sa.app.maps.LayerOrder;
import sa.app.maps.MapLayers;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Maps pane with the layer filter, layer stack and map sections. */
public final class MapsPane {

    private static final String FAVORITES = "maps.favorites";
    private static final String OLD_FAVORITES = "maps.favourites";
    private static final Color ONLINE = new Color(0x3CE63C);
    private static final String DRAG_KEY = "sa.layerKey";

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

        JButton add = tile("add", "Add", "Add a layer", true);
        add.setEnabled(layers.available());
        add.addActionListener(e -> addMenu(app, add).show(add, 0, add.getHeight()));
        JButton delete = tile("remove", "Delete", "Remove the selected layer", false);
        delete.addActionListener(e -> {
            if (selected[0] != null) {
                layers.layer(selected[0]).ifPresent(layers::remove);
                selected[0] = null;
                refresh[0].run();
            }
        });
        JButton goTo = tile("travel_explore", "Go To", "Fly to the selected layer", false);
        goTo.addActionListener(e -> {
            Optional<double[]> box = Optional.ofNullable(selected[0]).flatMap(layers::layer)
                .flatMap(MapLayers.Layer::bounds);
            if (box.isPresent() && app.activeGlobe() != null) {
                app.activeGlobe().flyToArea(box.get());
            } else if (selected[0] != null) {
                app.notify("That layer covers the whole world, so there is no one place to go to");
            }
        });
        JButton props = tile("settings", "Properties", "Opacity of the selected layer in the focused workspace", false);
        props.addActionListener(e -> Optional.ofNullable(selected[0]).flatMap(layers::layer)
            .ifPresent(l -> opacity(app, l, props)));
        JButton clear = new JButton("Clear");
        clear.addActionListener(e -> filter.setText(""));

        JPanel tiles = new JPanel(new java.awt.GridLayout(1, 4, 4, 0));
        tiles.setOpaque(false);
        tiles.setBorder(BorderFactory.createEmptyBorder(2, 2, 4, 2));
        for (JButton b : new JButton[] {add, delete, goTo, props}) {
            tiles.add(b);
        }
        tiles.setAlignmentX(Component.LEFT_ALIGNMENT);
        tiles.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, tiles.getPreferredSize().height));
        JPanel top = PaneKit.column();
        top.add(tiles);
        top.add(PaneKit.stretch(new JLabel("Layer Filter:"), new JComponent[] {filter}, clear));
        top.add(PaneKit.row(filterState));

        refresh[0] = () -> {
            list.removeAll();
            String q = filter.getText().trim().toLowerCase(Locale.ROOT);
            filterState.setText(q.isEmpty() ? "Layer Search Filter not active" : "Layer Search Filter active");
            filterState.setForeground(q.isEmpty() ? Theme.palette().textDim() : Theme.palette().alert());
            boolean picked = selected[0] != null && layers.layer(selected[0]).isPresent();
            delete.setEnabled(picked);
            goTo.setEnabled(picked);
            props.setEnabled(picked);
            Set<String> favs = favorites(app);
            GlobePane g = app.activeGlobe();

            JPanel favBody = PaneKit.column();
            // One section per catalog group, in catalog order.
            java.util.Map<String, JPanel> imageryGroups = new java.util.LinkedHashMap<>();
            imageryGroups.put("Imagery", PaneKit.column());
            JPanel elevationBody = PaneKit.column();
            JPanel modelBody = PaneKit.column();
            java.util.List<MapCatalog.Entry> imagery = new java.util.ArrayList<>();
            java.util.List<String> defaults = new java.util.ArrayList<>();
            for (MapLayers.Layer l : layers.layers()) {
                if (l.key().startsWith("custom") && l.isImagery()) {
                    defaults.add(l.key());
                }
            }
            int regionalHidden = 0;
            for (MapCatalog.Entry e : MapCatalog.ENTRIES) {
                if (e.kind() == MapCatalog.Kind.IMAGERY) {
                    imageryGroups.computeIfAbsent(e.group(), k -> PaneKit.column());
                    defaults.add(e.id());
                }
                if (!q.isEmpty() && !e.name().toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                // Regional maps only show while searching.
                if (e.regional() && q.isEmpty()) {
                    regionalHidden++;
                    continue;
                }
                if (e.kind() == MapCatalog.Kind.IMAGERY) {
                    imagery.add(e);
                } else {
                    (e.kind() == MapCatalog.Kind.SURFACE ? elevationBody : modelBody).add(
                        layerRow(app, e.id(), e.name(), e.keySetting(), g, favs, selected, refresh[0]));
                }
                if (favs.contains(e.id())) {
                    favBody.add(layerRow(app, e.id(), e.name(), e.keySetting(), g, favs, selected, refresh[0]));
                }
            }
            java.util.List<String> order = LayerOrder.merge(layers.paneOrder(), defaults);
            java.util.Map<String, MapCatalog.Entry> rows = new java.util.LinkedHashMap<>();
            for (MapCatalog.Entry e : imagery) {
                rows.put(e.id(), e);
            }
            for (MapLayers.Layer l : layers.layers()) {
                if (l.key().startsWith("custom") && (q.isEmpty() || l.name().toLowerCase(Locale.ROOT).contains(q))) {
                    if (l.isImagery()) {
                        rows.put(l.key(), new MapCatalog.Entry(l.key(), "Imagery", l.name(), null,
                            MapCatalog.Kind.IMAGERY, false, null));
                    } else {
                        modelBody.add(layerRow(app, l.key(), l.name(), null, g, favs, selected, refresh[0]));
                    }
                }
            }
            for (String key : order) {
                MapCatalog.Entry e = rows.get(key);
                if (e != null) {
                    JPanel body = imageryGroups.get(e.group());
                    JComponent row = layerRow(app, e.id(), e.name(), e.keySetting(), g, favs, selected, refresh[0]);
                    draggable(row, e.id(), body, (target, after) ->
                        layers.setPaneOrder(LayerOrder.move(order, e.id(), target, after)));
                    body.add(row);
                }
            }
            if (q.isEmpty() || "ellipsoid (no terrain)".contains(q)) {
                JCheckBox ellipsoid = new JCheckBox("Ellipsoid (no terrain)", "ellipsoid".equals(layers.surface()));
                ellipsoid.addActionListener(ev -> layers.setSurface("ellipsoid"));
                elevationBody.add(ellipsoid, 0);
            }

            JPanel widgets = PaneKit.column();
            for (Widgets.Widget w : Widgets.Widget.values()) {
                if (!q.isEmpty() && !w.label().toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                JCheckBox c = new JCheckBox(w.label(), Widgets.on(w));
                c.addActionListener(ev -> Widgets.set(w, c.isSelected()));
                widgets.add(c);
            }
            if (favBody.getComponentCount() == 0) {
                favBody.add(PaneKit.hint("Star a layer to keep it here."));
            }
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
            JPanel tools = PaneKit.column();
            for (Widgets.Tool t : Widgets.Tool.values()) {
                if (!q.isEmpty() && !t.label().toLowerCase(Locale.ROOT).contains(q)) {
                    continue;
                }
                JCheckBox c = new JCheckBox(t.label(), Widgets.on(t));
                c.addActionListener(ev -> Widgets.set(t, c.isSelected()));
                tools.add(c);
            }
            list.add(section("Extra Tools", tools));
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
        if (body.getComponentCount() == 0) {
            JPanel none = new JPanel();
            none.setVisible(false);
            return none;
        }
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
        row.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 4));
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

    // Add choices, the same imports the Maps tab offers.
    private static JPopupMenu addMenu(AppContext app, Component parent) {
        JPopupMenu m = new JPopupMenu();
        Object[][] items = {
            {"Connect to Imagery Server", (Runnable) () -> AddLayerDialog.show(parent, app)},
            {"Load Imagery Files", (Runnable) () -> sa.app.maps.ImageryFiles.load(parent, app)},
            {"Load Model Files", (Runnable) () -> sa.app.maps.ModelFiles.load(parent, app)},
            {"Load Elevation Files", (Runnable) () -> sa.app.maps.ElevationTools.load(parent, app)},
            {"Add Imagery Overlay", (Runnable) () -> app.imageOverlays.open(parent)},
            {"Add KML/KMZ Overlay", (Runnable) () -> sa.app.maps.FileImport.choose(parent, app)},
            {"Add SHP Overlay", (Runnable) () -> sa.app.maps.FileImport.choose(parent, app, "SHP")},
        };
        for (Object[] row : items) {
            JMenuItem item = new JMenuItem((String) row[0]);
            item.addActionListener(a -> ((Runnable) row[1]).run());
            m.add(item);
        }
        return m;
    }

    // Square bordered button with its symbol over its name, and a menu arrow under the name when asked.
    private static JButton tile(String icon, String label, String tip, boolean arrow) {
        JLabel symbol = new JLabel(Icons.get(icon, 20), JLabel.CENTER);
        JLabel name = new JLabel(label, JLabel.CENTER);
        name.setFont(name.getFont().deriveFont(Theme.size(12f)));
        JLabel more = new JLabel(arrow ? Icons.get("keyboard_arrow_down", 12) : null, JLabel.CENTER);
        JButton b = new JButton() {
            @Override
            public void setEnabled(boolean on) {
                super.setEnabled(on);
                symbol.setEnabled(on);
                name.setEnabled(on);
                more.setEnabled(on);
            }
        };
        symbol.setDisabledIcon(Icons.get(icon, 20, Theme.palette().textDim()));
        b.setLayout(new BorderLayout(0, 2));
        b.add(symbol, BorderLayout.NORTH);
        b.add(name, BorderLayout.CENTER);
        b.add(more, BorderLayout.SOUTH);
        b.setToolTipText(tip);
        sa.app.ui.Keys.tabOnly(b);
        b.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Theme.palette().line()),
            BorderFactory.createEmptyBorder(6, 1, arrow ? 2 : 14, 1)));
        b.setPreferredSize(new java.awt.Dimension(Math.round(Theme.size(70f)), Math.round(Theme.size(70f))));
        return b;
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

    // Lets a layer row be dragged above or below another row of the same group.
    private static void draggable(JComponent row, String key, JPanel body,
                                  java.util.function.BiConsumer<String, Boolean> drop) {
        row.putClientProperty(DRAG_KEY, key);
        row.setToolTipText("Drag to change the draw order");
        MouseAdapter drag = new MouseAdapter() {
            private java.awt.Point start;
            private boolean dragging;
            private JComponent target;
            private boolean after;

            @Override
            public void mousePressed(MouseEvent e) {
                start = e.getLocationOnScreen();
                dragging = false;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (start == null || (!dragging && e.getLocationOnScreen().distance(start) < 5)) {
                    return;
                }
                dragging = true;
                body.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                java.awt.Point p = javax.swing.SwingUtilities.convertPoint((Component) e.getSource(), e.getPoint(), body);
                target = null;
                for (Component c : body.getComponents()) {
                    if (c instanceof JComponent j && j.getClientProperty(DRAG_KEY) != null) {
                        mark(j, 0);
                        if (p.y >= c.getY() && p.y < c.getY() + c.getHeight()) {
                            target = j;
                            after = p.y > c.getY() + c.getHeight() / 2;
                        }
                    }
                }
                if (target != null && target != row) {
                    mark(target, after ? 2 : 1);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                body.setCursor(null);
                if (!dragging) {
                    return;
                }
                dragging = false;
                for (Component c : body.getComponents()) {
                    if (c instanceof JComponent j && j.getClientProperty(DRAG_KEY) != null) {
                        mark(j, 0);
                    }
                }
                if (target != null && target != row) {
                    drop.accept((String) target.getClientProperty(DRAG_KEY), after);
                }
            }
        };
        row.addMouseListener(drag);
        row.addMouseMotionListener(drag);
        for (Component c : row.getComponents()) {
            if (c instanceof JLabel) {
                c.addMouseListener(drag);
                c.addMouseMotionListener(drag);
            }
        }
    }

    // Draws a drop line above or below a row, or clears it.
    private static void mark(JComponent row, int where) {
        Color line = Theme.palette().accentBold();
        row.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(where == 1 ? 2 : 0, 0, where == 2 ? 2 : 0, 0, line),
            BorderFactory.createEmptyBorder(where == 1 ? 0 : 2, 2, where == 2 ? 0 : 2, 4)));
    }
}
