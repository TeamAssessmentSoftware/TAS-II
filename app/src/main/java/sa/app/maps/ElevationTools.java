package sa.app.maps;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import sa.app.AppContext;
import sa.app.ui.PaneKit;
import sa.core.dted.Dted;

/** Load Elevation Files and Terrain Discovery, for DTED the user brings in. */
public final class ElevationTools {

    public static final String SAVED = "elevation.files";
    private static final String LAYER = "terrain-discovery";
    private static final Color[] MODEL_COLORS = {new Color(0x4FC3F7), new Color(0xFFB74D), new Color(0x81C784),
        new Color(0xE57373), new Color(0xBA68C8), new Color(0xFFF176)};
    private static final double[] RAMP_HEIGHTS = {-50, 0, 300, 800, 1500, 2500, 4000};
    private static final Color[] RAMP_COLORS = {new Color(0x2166AC), new Color(0x1A9850), new Color(0x91CF60),
        new Color(0xFEE08B), new Color(0xFC8D59), new Color(0xD73027), Color.WHITE};

    private enum Mode {
        COVERAGE("Coverage"), RESOLUTION("Resolution"), TERRAIN_IMAGE("Terrain Image");

        final String label;

        Mode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static MapLayers.Layer shown;

    private ElevationTools() {
    }

    /** Asks for DTED files or folders, loads them in the background and remembers them for next time. */
    public static void load(Component parent, AppContext app) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Load Elevation Files");
        fc.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        fc.setMultiSelectionEnabled(true);
        fc.setFileFilter(new FileNameExtensionFilter("DTED (.dt0, .dt1, .dt2), a folder of them, or terrain heights"
            + " from Map Set Builder (.mbtiles)", "dt0", "dt1", "dt2", "dt3", "mbtiles"));
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        List<Path> picked = new ArrayList<>();
        for (File f : fc.getSelectedFiles()) {
            picked.add(f.toPath());
        }
        loadAll(app, picked, true);
    }

    /** Loads the elevation files saved from earlier runs. */
    public static void restore(AppContext app) {
        String saved = app.settings.get(SAVED, "");
        List<Path> sources = new ArrayList<>();
        for (String line : saved.split("\n")) {
            if (!line.isBlank()) {
                sources.add(Path.of(line.strip()));
            }
        }
        if (!sources.isEmpty()) {
            loadAll(app, sources, false);
        }
    }

    /** Loads elevation files, such as a map set's terrain heights, and remembers them for the next start. */
    public static void connect(AppContext app, List<Path> sources) {
        loadAll(app, sources, true);
    }

    private static void loadAll(AppContext app, List<Path> sources, boolean tell) {
        Thread.ofVirtual().name("dted-load").start(() -> {
            int cells = 0;
            List<String> failed = new ArrayList<>();
            for (Path p : sources) {
                try {
                    cells += app.elevationFiles.load(p);
                } catch (IOException e) {
                    failed.add(p.getFileName() + ": " + e.getMessage());
                }
            }
            int loaded = cells;
            long tiles = sources.stream().filter(p -> app.elevationFiles.models().stream()
                .anyMatch(m -> m.source().equals(p) && m.isTiles())).count();
            SwingUtilities.invokeLater(() -> {
                save(app);
                app.layers.reloadTerrain();
                if (tell || !failed.isEmpty()) {
                    List<String> parts = new ArrayList<>();
                    if (loaded > 0) {
                        parts.add(loaded + " DTED cell" + (loaded == 1 ? "" : "s"));
                    }
                    if (tiles > 0) {
                        parts.add(tiles + " terrain height file" + (tiles == 1 ? "" : "s"));
                    }
                    app.notify((parts.isEmpty() ? "" : "Loaded " + String.join(" and ", parts))
                        + (failed.isEmpty() ? "" : (parts.isEmpty() ? "" : "; ") + "could not load "
                        + String.join(", ", failed)));
                }
            });
        });
    }

    private static void save(AppContext app) {
        Set<Path> sources = new LinkedHashSet<>();
        app.elevationFiles.models().forEach(m -> sources.add(m.source()));
        app.settings.set(SAVED, ElevationFiles.join(sources));
    }

    /** The Terrain Discovery pane, which shows where loaded DTED covers, how fine it is, and its heights. */
    public static JComponent discovery(AppContext app) {
        JComboBox<Mode> mode = new JComboBox<>(Mode.values());
        DefaultListModel<ElevationFiles.Model> models = new DefaultListModel<>();
        JList<ElevationFiles.Model> list = new JList<>(models);
        list.setCellRenderer((l, m, i, selected, focus) -> {
            JLabel c = new JLabel(m.name() + (m.isTiles() ? " (terrain heights)" : " (" + m.cells().size() + " cells)"));
            c.setOpaque(true);
            c.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            c.setBackground(selected ? l.getSelectionBackground() : l.getBackground());
            c.setForeground(MODEL_COLORS[i % MODEL_COLORS.length]);
            return c;
        });
        Runnable reload = () -> {
            models.clear();
            app.elevationFiles.models().forEach(models::addElement);
            if (!models.isEmpty() && list.isSelectionEmpty()) {
                list.setSelectionInterval(0, models.size() - 1);
            }
        };
        app.elevationFiles.addListener(() -> SwingUtilities.invokeLater(reload));
        reload.run();
        JLabel legend = PaneKit.hint("");
        Runnable describe = () -> legend.setText(switch ((Mode) mode.getSelectedItem()) {
            case COVERAGE -> "Each model in its own color, as listed. Load DTED with Load Elevation Files first.";
            case RESOLUTION -> "Red DTED 0 (about 900 m posts), yellow DTED 1 (90 m), green DTED 2 (30 m), blue finer.";
            case TERRAIN_IMAGE -> "Heights from blue below sea level through green, yellow and red to white above"
                + " 4,000 m; black where the data is void.";
        });
        mode.addActionListener(e -> describe.run());
        describe.run();

        JButton calculate = PaneKit.command("Calculate", "landscape_2", () -> {
            List<ElevationFiles.Model> picked = list.getSelectedValuesList();
            if (picked.isEmpty()) {
                app.notify("Terrain Discovery: load and select an elevation model first");
                return;
            }
            show(app, (Mode) mode.getSelectedItem(), picked);
        });
        JButton clear = PaneKit.command("Clear", "close", () -> clear(app));
        JButton unload = PaneKit.command("Unload", "delete", () -> {
            list.getSelectedValuesList().forEach(app.elevationFiles::unload);
            save(app);
            app.layers.reloadTerrain();
            clear(app);
        });
        JPanel top = PaneKit.column();
        top.add(PaneKit.row(new JLabel("Visualization"), mode));
        top.add(PaneKit.row(calculate, clear, unload));
        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        page.add(top, BorderLayout.NORTH);
        page.add(new JScrollPane(list), BorderLayout.CENTER);
        page.add(legend, BorderLayout.SOUTH);
        return page;
    }

    private static void show(AppContext app, Mode mode, List<ElevationFiles.Model> picked) {
        clear(app);
        List<ElevationFiles.Model> all = app.elevationFiles.models();
        List<Dted.Cell> cells = new ArrayList<>();
        List<Color> colors = new ArrayList<>();
        for (ElevationFiles.Model m : picked) {
            Color c = MODEL_COLORS[Math.max(0, all.indexOf(m)) % MODEL_COLORS.length];
            for (Dted.Cell cell : m.cells()) {
                cells.add(cell);
                colors.add(c);
            }
        }
        String url = app.tiles.register(LAYER, (z, x, y) -> tile(mode, cells, colors, z, x, y));
        shown = app.layers.addCustom(new sa.engine.ImagerySource.UrlTemplate("Terrain Discovery (" + mode + ")", url,
            java.util.Map.of(), 0, 16, 256, false, "", 0));
        if (shown != null) {
            shown.setBounds(new double[] {cells.stream().mapToDouble(Dted.Cell::west).min().orElse(-180),
                cells.stream().mapToDouble(Dted.Cell::south).min().orElse(-90),
                cells.stream().mapToDouble(Dted.Cell::east).max().orElse(180),
                cells.stream().mapToDouble(Dted.Cell::north).max().orElse(90)});
        }
    }

    private static void clear(AppContext app) {
        if (shown != null) {
            app.layers.remove(shown);
            shown = null;
        }
        app.tiles.unregister(LAYER);
    }

    // Colors one Web Mercator tile by the chosen visualization, or returns null where no picked cell reaches it.
    static BufferedImage tile(Mode mode, List<Dted.Cell> cells, List<Color> colors, int z, int x, int y) {
        double north = TileServer.latitude(y, z);
        double south = TileServer.latitude(y + 1.0, z);
        double west = TileServer.longitude(x, z);
        double east = TileServer.longitude(x + 1.0, z);
        boolean any = cells.stream().anyMatch(c -> c.west() <= east && c.east() >= west && c.south() <= north
            && c.north() >= south);
        if (!any) {
            return null;
        }
        BufferedImage img = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        for (int py = 0; py < 256; py++) {
            double lat = TileServer.latitude(y + (py + 0.5) / 256.0, z);
            for (int px = 0; px < 256; px++) {
                double lon = TileServer.longitude(x + (px + 0.5) / 256.0, z);
                // The last picked cell that covers the point wins, so finer models drawn later show on top.
                for (int i = cells.size() - 1; i >= 0; i--) {
                    Dted.Cell c = cells.get(i);
                    if (c.covers(lat, lon)) {
                        img.setRGB(px, py, color(mode, c, colors.get(i), lat, lon));
                        break;
                    }
                }
            }
        }
        return img;
    }

    private static int color(Mode mode, Dted.Cell c, Color model, double lat, double lon) {
        return switch (mode) {
            case COVERAGE -> withAlpha(model, 120);
            case RESOLUTION -> withAlpha(c.level() <= 0 ? new Color(0xE53935) : c.level() == 1 ? new Color(0xFDD835)
                : c.level() == 2 ? new Color(0x43A047) : new Color(0x1E88E5), 120);
            case TERRAIN_IMAGE -> {
                double h = c.height(lat, lon);
                yield Double.isNaN(h) ? 0xFF000000 : withAlpha(ramp(h), 215);
            }
        };
    }

    private static Color ramp(double h) {
        if (h <= RAMP_HEIGHTS[0]) {
            return RAMP_COLORS[0];
        }
        for (int i = 1; i < RAMP_HEIGHTS.length; i++) {
            if (h <= RAMP_HEIGHTS[i]) {
                double t = (h - RAMP_HEIGHTS[i - 1]) / (RAMP_HEIGHTS[i] - RAMP_HEIGHTS[i - 1]);
                Color a = RAMP_COLORS[i - 1];
                Color b = RAMP_COLORS[i];
                return new Color((int) (a.getRed() + t * (b.getRed() - a.getRed())),
                    (int) (a.getGreen() + t * (b.getGreen() - a.getGreen())),
                    (int) (a.getBlue() + t * (b.getBlue() - a.getBlue())));
            }
        }
        return RAMP_COLORS[RAMP_COLORS.length - 1];
    }

    private static int withAlpha(Color c, int alpha) {
        return (alpha << 24) | (c.getRGB() & 0xFFFFFF);
    }
}
