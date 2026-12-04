package sa.app.maps;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import sa.app.AppContext;
import sa.app.Product;
import sa.app.globe.DrawnShapes;
import sa.app.globe.GlobePane;
import sa.app.globe.ItemGraphics;
import sa.app.model.Drawings;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.TakGraphics;
import sa.core.geo.GeoPoint;
import sa.core.geo.TileCover;

/** The Map Set Builder pane, which saves the chosen maps over an area so they work without a network. */
public final class MapSetBuilder {

    public static final String PANE = "mapset";
    private static final String FOLDER = "mapsets.folder";
    // Tiles the suggested top zoom stays under.
    private static final long SUGGESTED_TILES = 20_000;
    // Bytes per tile assumed until a sample tile has been fetched.
    private static final int GUESS_BYTES = 25_000;
    private static final Color AREA_COLOR = new Color(0xFFE35E);

    // An area or a path a map set can cover, from a shape on the map.
    private record Area(String uid, String label, List<GeoPoint> points, boolean path) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final AppContext app;
    private final Component parent;
    private final JComboBox<Area> shape = new JComboBox<>();
    private final JComboBox<String> newKind = new JComboBox<>(new String[] {"Rectangle", "Polygon", "Path"});
    private final JSpinner width = new JSpinner(new SpinnerNumberModel(500, 10, 100_000, 50));
    private final JPanel layerBox = PaneKit.column();
    private final Map<JCheckBox, MapSets.Choice> layerChecks = new LinkedHashMap<>();
    private final JSpinner from = new JSpinner(new SpinnerNumberModel(0, 0, 22, 1));
    private final JSpinner to = new JSpinner(new SpinnerNumberModel(16, 0, 22, 1));
    private final JLabel estimate = new JLabel(" ");
    private final JTextField folder = new JTextField();
    private final JTextField name = new JTextField("Map Set 1");
    private final JLabel where = PaneKit.hint(" ");
    private final JLabel adds = PaneKit.hint("Adds to the map set already there");
    private final JCheckBox connect = new JCheckBox("Connect to map set when completed", true);
    private final JProgressBar bar = new JProgressBar();
    private final JLabel status = PaneKit.hint(" ");
    private final JButton build;
    private final List<JComponent> inputs = new ArrayList<>();
    // Bytes of one sample tile for each layer and zoom.
    private final Map<String, Integer> samples = new ConcurrentHashMap<>();
    private final AtomicLong estimates = new AtomicLong();
    private final Timer debounce;
    private final Timer shapesLater;
    private volatile boolean running;
    private volatile boolean stopping;
    // The last estimate of the map set's size in bytes, or zero before one finished.
    private volatile double plannedBytes;

    private MapSetBuilder(AppContext app, Component parent) {
        this.app = app;
        this.parent = parent;
        this.debounce = new Timer(350, e -> estimate());
        debounce.setRepeats(false);
        this.shapesLater = new Timer(400, e -> refreshShapes());
        shapesLater.setRepeats(false);
        this.build = PaneKit.command("Build", "download", this::buildOrStop);
    }

    /** Builds the pane for the Maps tab's Map Set Builder button. */
    public static JComponent pane(AppContext app, Component parent) {
        return new MapSetBuilder(app, parent).page();
    }

    private JComponent page() {
        folder.setText(app.settings.get(FOLDER, defaultFolder().toString()));
        JButton draw = PaneKit.command("Create New Shape", "draw", this::drawShape);
        JButton pick = PaneKit.command("...", "folder_open", this::pickFolder);
        JPanel area = PaneKit.column();
        area.add(PaneKit.stretch(new JLabel("Existing Shape"), new JComponent[] {shape}));
        area.add(PaneKit.row(new JLabel("New Shape"), newKind, draw));
        area.add(PaneKit.row(new JLabel("Path Width (m)"), width));
        JPanel detail = PaneKit.column();
        detail.add(PaneKit.row(new JLabel("Zoom From"), from, new JLabel("To"), to));
        detail.add(PaneKit.row(estimate));
        JPanel save = PaneKit.column();
        save.add(PaneKit.stretch(new JLabel("Folder"), new JComponent[] {folder}, pick));
        save.add(PaneKit.stretch(new JLabel("Name"), new JComponent[] {name}));
        save.add(PaneKit.row(where));
        save.add(PaneKit.row(adds));
        save.add(PaneKit.row(connect));
        PaneKit.Stack stack = new PaneKit.Stack();
        stack.add(PaneKit.row(PaneKit.hint("Pick or draw an area on the map, choose the maps to save and how far in,"
            + " then Build. A map set adds to what is already saved, so Build again resumes a stopped one.")));
        stack.add(new PaneKit.Section("Area", area));
        stack.add(new PaneKit.Section("Maps", layerBox));
        stack.add(new PaneKit.Section("Detail", detail));
        stack.add(new PaneKit.Section("Save To", save));
        bar.setStringPainted(true);
        bar.setString("");
        JPanel bottom = PaneKit.column();
        bottom.add(PaneKit.row(build));
        bottom.add(PaneKit.stretch(new JComponent[] {bar}));
        bottom.add(PaneKit.row(status));
        inputs.addAll(List.of(shape, newKind, draw, width, from, to, folder, pick, name, connect));

        shape.addActionListener(e -> {
            Area a = (Area) shape.getSelectedItem();
            width.setEnabled(!running && a != null && a.path());
            suggestTop();
        });
        width.addChangeListener(e -> suggestTop());
        from.addChangeListener(e -> debounce.restart());
        to.addChangeListener(e -> debounce.restart());
        DocumentListener whereChanged = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                showWhere();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                showWhere();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                showWhere();
            }
        };
        folder.getDocument().addDocumentListener(whereChanged);
        name.getDocument().addDocumentListener(whereChanged);
        app.store.addListener((item, removed) -> SwingUtilities.invokeLater(shapesLater::restart));
        app.layers.addListener(() -> SwingUtilities.invokeLater(this::refreshLayers));
        refreshShapes();
        refreshLayers();
        showWhere();

        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(6, 4, 8, 4));
        page.add(stack.scroller(), BorderLayout.CENTER);
        page.add(bottom, BorderLayout.SOUTH);
        return page;
    }

    // Lists the shapes on the map that can bound a map set, keeping the one picked.
    private void refreshShapes() {
        Area picked = (Area) shape.getSelectedItem();
        List<Area> areas = new ArrayList<>();
        for (MapItem it : new ArrayList<>(app.store.all())) {
            Area a = areaOf(it);
            if (a != null) {
                areas.add(a);
            }
        }
        List<Area> now = new ArrayList<>();
        for (int i = 0; i < shape.getItemCount(); i++) {
            now.add(shape.getItemAt(i));
        }
        if (now.equals(areas)) {
            return;
        }
        shape.removeAllItems();
        areas.forEach(shape::addItem);
        Area keep = picked == null ? null : areas.stream().filter(a -> a.uid().equals(picked.uid())).findFirst()
            .orElse(null);
        shape.setSelectedItem(keep != null ? keep : areas.isEmpty() ? null : areas.get(areas.size() - 1));
    }

    // The area or path a map item's shape gives, or null for items that are not shapes.
    private static Area areaOf(MapItem it) {
        TakGraphics.Shape s = it.shape().orElse(null);
        if (s == null || s.kind() == TakGraphics.ShapeKind.RANGE_FAN) {
            return null;
        }
        List<List<GeoPoint>> lines = ItemGraphics.outlines(s);
        List<GeoPoint> best = null;
        for (List<GeoPoint> l : lines) {
            if (l.size() >= 2 && (best == null || extent(l) > extent(best))) {
                best = l;
            }
        }
        if (best == null || (s.closed() && best.size() < 3)) {
            return null;
        }
        String kind = s.closed() ? "area" : "path";
        return new Area(it.uid(), it.title() + " (" + kind + ")", List.copyOf(best), !s.closed());
    }

    private static double extent(List<GeoPoint> pts) {
        double minLat = 90;
        double maxLat = -90;
        double minLon = 360;
        double maxLon = -360;
        for (GeoPoint p : pts) {
            minLat = Math.min(minLat, p.latitude());
            maxLat = Math.max(maxLat, p.latitude());
            minLon = Math.min(minLon, p.longitude());
            maxLon = Math.max(maxLon, p.longitude());
        }
        return (maxLat - minLat) + (maxLon - minLon);
    }

    // Lists the maps on the globe with what each can save, keeping what was ticked.
    private void refreshLayers() {
        Map<String, Boolean> ticked = new LinkedHashMap<>();
        layerChecks.forEach((box, c) -> ticked.put(c.name(), box.isSelected()));
        List<MapSets.Choice> choices = MapSets.choices(app.layers);
        layerBox.removeAll();
        layerChecks.clear();
        boolean anyTicked = ticked.containsValue(true);
        boolean first = true;
        for (MapSets.Choice c : choices) {
            JCheckBox box = new JCheckBox(c.allowed() ? c.name() : c.name() + " (cannot be saved)");
            if (c.allowed()) {
                boolean on = ticked.containsKey(c.name()) ? ticked.get(c.name()) : !anyTicked && first && !c.heights();
                box.setSelected(on);
                first = first && c.heights();
                box.setToolTipText(c.heights() ? "Heights for the 3D terrain and the Elev readout, up to zoom 15"
                    : "Zooms " + c.minZoom() + " to " + c.maxZoom());
            } else {
                box.setEnabled(false);
                box.setToolTipText("This map cannot be saved because " + c.refusal());
            }
            box.addActionListener(e -> suggestTop());
            layerChecks.put(box, c);
            layerBox.add(PaneKit.row(box));
        }
        layerBox.revalidate();
        layerBox.repaint();
        suggestTop();
    }

    private List<MapSets.Choice> picked() {
        List<MapSets.Choice> out = new ArrayList<>();
        layerChecks.forEach((box, c) -> {
            if (box.isSelected() && c.allowed()) {
                out.add(c);
            }
        });
        return out;
    }

    // The tiles the picked shape covers, or null with the reason shown when it cannot cover any.
    private TileCover cover() {
        Area a = (Area) shape.getSelectedItem();
        if (a == null) {
            return null;
        }
        try {
            return a.path() ? TileCover.path(a.points(), ((Number) width.getValue()).doubleValue())
                : TileCover.area(a.points());
        } catch (IllegalArgumentException e) {
            estimate.setText("This shape cannot be used: " + e.getMessage());
            return null;
        }
    }

    // Sets the top zoom to the finest the picked maps serve that keeps the map set to a moderate size.
    private void suggestTop() {
        if (running) {
            return;
        }
        TileCover c = cover();
        List<MapSets.Choice> maps = picked();
        if (c != null && !maps.isEmpty()) {
            int finest = maps.stream().mapToInt(MapSets.Choice::maxZoom).max().orElse(16);
            int top = Math.min(finest, 4);
            for (int z = top; z <= finest; z++) {
                long n = 0;
                for (MapSets.Choice m : maps) {
                    n += MapSets.tiles(c, m, (Integer) from.getValue(), z);
                }
                if (n > SUGGESTED_TILES) {
                    break;
                }
                top = z;
            }
            to.setValue(top);
        }
        debounce.restart();
    }

    // Counts the tiles and estimates the size in the background, from one sample tile per map.
    private void estimate() {
        TileCover c = cover();
        List<MapSets.Choice> maps = picked();
        int lo = (Integer) from.getValue();
        int hi = (Integer) to.getValue();
        long id = estimates.incrementAndGet();
        plannedBytes = 0;
        if (c == null) {
            if (shape.getSelectedItem() == null) {
                estimate.setText("Pick a shape or draw a new one");
            }
            return;
        }
        if (maps.isEmpty() || lo > hi) {
            estimate.setText(maps.isEmpty() ? "Tick at least one map to save" : "Zoom From must not be above To");
            return;
        }
        estimate.setText("Counting tiles...");
        double[] b = c.bounds();
        double lat = (b[1] + b[3]) / 2;
        double lon = GeoPoint.normalizeLongitude((b[0] + b[2]) / 2);
        Thread.ofVirtual().name("mapset-estimate").start(() -> {
            long tiles = 0;
            double bytes = 0;
            for (MapSets.Choice m : maps) {
                long n = MapSets.tiles(c, m, lo, hi);
                tiles += n;
                int z = Math.max(m.minZoom(), Math.min(hi, m.maxZoom()));
                bytes += (double) n * sampleBytes(m, z, lat, lon);
                if (estimates.get() != id) {
                    return;
                }
            }
            long count = tiles;
            double size = bytes;
            SwingUtilities.invokeLater(() -> {
                if (estimates.get() != id) {
                    return;
                }
                plannedBytes = size;
                String text = String.format(Locale.US, "About %,d tiles, %s", count, megabytes(size));
                if (count > MapSets.MAX_TILES) {
                    text += String.format(Locale.US, ". That is over the limit of %,d; draw a smaller shape or lower To",
                        MapSets.MAX_TILES);
                }
                estimate.setText(text);
            });
        });
    }

    // The size of one tile of a map near the middle of the area, fetched once per map and zoom.
    private int sampleBytes(MapSets.Choice m, int z, double lat, double lon) {
        String key = m.name() + "@" + z;
        Integer known = samples.get(key);
        if (known != null) {
            return known;
        }
        double n = 1L << z;
        int x = (int) Math.max(0, Math.min(n - 1, Math.floor((lon + 180) / 360 * n)));
        double r = Math.toRadians(Math.max(-85.05, Math.min(85.05, lat)));
        int y = (int) Math.max(0, Math.min(n - 1, Math.floor((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI)
            / 2 * n)));
        try {
            byte[] sample = MapSets.sample(m, z, x, y);
            if (sample != null) {
                samples.put(key, sample.length);
                return sample.length;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return GUESS_BYTES;
    }

    // Starts drawing a new shape on the focused workspace, which then bounds the map set.
    private void drawShape() {
        GlobePane g = app.activeGlobe();
        if (g == null) {
            app.notify("Map Set Builder: open a workspace first");
            return;
        }
        String kind = Objects.requireNonNull((String) newKind.getSelectedItem());
        Drawings.Kind draw = switch (kind) {
            case "Rectangle" -> Drawings.Kind.RECTANGLE;
            case "Polygon" -> Drawings.Kind.POLYGON;
            default -> Drawings.Kind.POLYLINE;
        };
        String prompt = draw == Drawings.Kind.RECTANGLE ? "Click one corner of the map set area, then the opposite one."
            : "Click each point of the map set " + (draw == Drawings.Kind.POLYGON ? "area" : "path")
                + ". Double click or Enter to finish. Esc to cancel.";
        g.armDraw(draw, false, prompt, pts -> {
            String uid = java.util.UUID.randomUUID().toString();
            String title = "Map Set " + (draw == Drawings.Kind.POLYLINE ? "Path " : "Area ") + (shape.getItemCount() + 1);
            DrawnShapes.toCot(uid, draw, false, pts, title, AREA_COLOR, app.comms.identity(), Instant.now())
                .ifPresent(e -> {
                    app.store.put(MapItem.from(e, MapItem.Origin.MINE));
                    refreshShapes();
                    for (int i = 0; i < shape.getItemCount(); i++) {
                        if (shape.getItemAt(i).uid().equals(uid)) {
                            shape.setSelectedIndex(i);
                        }
                    }
                });
        });
    }

    private void pickFolder() {
        JFileChooser fc = new JFileChooser(folder.getText());
        fc.setDialogTitle("Map Set Folder");
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            folder.setText(fc.getSelectedFile().getAbsolutePath());
        }
    }

    // The folder the map set goes in, or null when the name cannot be a folder name.
    private Path target() {
        String n = name.getText().strip();
        if (n.isEmpty() || n.equals(".") || n.equals("..") || n.matches(".*[\\\\/:*?\"<>|].*")
            || folder.getText().isBlank()) {
            return null;
        }
        try {
            return Path.of(folder.getText().strip()).resolve(n);
        } catch (java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    private void showWhere() {
        Path t = target();
        where.setText(t == null ? "Enter a folder and a name without \\ / : * ? \" < > |" : shortPath(t));
        where.setToolTipText(t == null ? null : t.toString());
        adds.setVisible(t != null && Files.isDirectory(t));
    }

    // A long path cut to its last three folders so it fits the pane.
    private static String shortPath(Path p) {
        String full = p.toString();
        int n = p.getNameCount();
        return full.length() <= 44 || n <= 3 ? full : "..." + java.io.File.separator + p.subpath(n - 3, n);
    }

    private void buildOrStop() {
        if (running) {
            stopping = true;
            build.setEnabled(false);
            status.setText("Stopping after the tiles on their way...");
            return;
        }
        TileCover c = cover();
        List<MapSets.Choice> maps = picked();
        Path t = target();
        int lo = (Integer) from.getValue();
        int hi = (Integer) to.getValue();
        String problem = c == null ? "pick a shape or draw a new one"
            : maps.isEmpty() ? "tick at least one map to save"
            : lo > hi ? "Zoom From must not be above To"
            : t == null ? "enter a folder and a name for the map set" : null;
        long tiles = 0;
        if (problem == null) {
            for (MapSets.Choice m : maps) {
                tiles += MapSets.tiles(c, m, lo, hi);
            }
            if (tiles > MapSets.MAX_TILES) {
                problem = String.format(Locale.US, "%,d tiles is over the limit of %,d; draw a smaller shape or lower To",
                    tiles, MapSets.MAX_TILES);
            } else if (tiles == 0) {
                problem = "the picked maps have no tiles at those zooms";
            }
        }
        if (problem == null) {
            problem = spaceProblem(t, tiles);
        }
        if (problem != null) {
            status.setText("Cannot build yet: " + problem + ".");
            return;
        }
        app.settings.set(FOLDER, folder.getText().strip());
        MapSets.Plan plan = new MapSets.Plan(c, maps, lo, hi, t);
        running = true;
        stopping = false;
        inputs.forEach(i -> i.setEnabled(false));
        layerChecks.keySet().forEach(b -> b.setEnabled(false));
        build.setText("Cancel");
        bar.setMaximum((int) Math.max(1, tiles));
        bar.setValue(0);
        bar.setString("Starting");
        status.setText(" ");
        boolean link = connect.isSelected();
        Thread.ofVirtual().name("mapset-build").start(() -> {
            MapSets.Result result = null;
            String error = null;
            try {
                result = MapSets.build(plan, p -> SwingUtilities.invokeLater(() -> showProgress(p)), () -> stopping);
            } catch (IOException | RuntimeException e) {
                error = e.getMessage();
            }
            MapSets.Result done = result;
            String failure = error;
            SwingUtilities.invokeLater(() -> finished(plan, done, failure, link));
        });
    }

    // Says why the folder's disk cannot take the map set, or null when there is room.
    private String spaceProblem(Path t, long tiles) {
        double need = plannedBytes > 0 ? plannedBytes : (double) tiles * GUESS_BYTES;
        Path existing = t;
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return "the folder's drive cannot be found";
        }
        try {
            long free = Files.getFileStore(existing).getUsableSpace();
            if (free < need * 1.2 + 100_000_000) {
                return "the drive has " + megabytes(free) + " free, too little for about " + megabytes(need);
            }
        } catch (IOException e) {
            return "the folder's drive cannot be read: " + e.getMessage();
        }
        return null;
    }

    private void showProgress(MapSets.Progress p) {
        bar.setMaximum((int) Math.max(1, Math.min(Integer.MAX_VALUE, p.total())));
        bar.setValue((int) Math.min(Integer.MAX_VALUE, p.done()));
        bar.setString(String.format(Locale.US, "%,d of %,d tiles", p.done(), p.total()));
        status.setText((p.layer().isEmpty() ? "" : "Saving " + p.layer() + ": ") + megabytes(p.bytes()) + " saved"
            + (p.missing() > 0 ? String.format(Locale.US, ", %,d not on the server", p.missing()) : "")
            + (p.failed() > 0 ? String.format(Locale.US, ", %,d failed", p.failed()) : ""));
    }

    private void finished(MapSets.Plan plan, MapSets.Result r, String error, boolean link) {
        running = false;
        stopping = false;
        inputs.forEach(i -> i.setEnabled(true));
        Area a = (Area) shape.getSelectedItem();
        width.setEnabled(a != null && a.path());
        layerChecks.forEach((box, c) -> box.setEnabled(c.allowed()));
        build.setText("Build");
        build.setEnabled(true);
        showWhere();
        if (r == null) {
            bar.setString("Failed");
            status.setText("The map set could not be written: " + error);
            app.notify("Map Set Builder: could not write " + plan.folder().getFileName() + ": " + error);
            return;
        }
        String text = String.format(Locale.US, "%s %s: %,d tiles saved (%s)%s%s%s.",
            r.stopped() ? "Stopped" : "Built", plan.folder().getFileName(), r.saved(), megabytes(r.bytes()),
            r.had() > 0 ? String.format(Locale.US, ", %,d already there", r.had()) : "",
            r.missing() > 0 ? String.format(Locale.US, ", %,d not on the server", r.missing()) : "",
            r.failed() > 0 ? String.format(Locale.US, ", %,d failed; Build again to retry them", r.failed()) : "");
        bar.setString(r.stopped() ? "Stopped" : "Done");
        status.setText(text);
        app.notify("Map Set Builder: " + text);
        if (link && r.saved() + r.had() > 0) {
            if (!r.imagery().isEmpty()) {
                ImageryFiles.connect(app, r.imagery(), true);
            }
            if (!r.heights().isEmpty()) {
                ElevationTools.connect(app, r.heights());
            }
        }
    }

    private static String megabytes(double bytes) {
        return bytes >= 1e9 ? String.format(Locale.US, "%.1f GB", bytes / 1e9)
            : String.format(Locale.US, "%.1f MB", bytes / 1e6);
    }

    // Documents/TAS II Map Sets, or a folder in the data folder when tests set their own.
    private static Path defaultFolder() {
        if (Product.customDataDir()) {
            return Product.dataDir().resolve("Map Sets");
        }
        Path home = Path.of(System.getProperty("user.home"));
        Path documents = home.resolve("Documents");
        return (Files.isDirectory(documents) ? documents : home).resolve("TAS II Map Sets");
    }
}
