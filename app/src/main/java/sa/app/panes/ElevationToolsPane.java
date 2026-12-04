package sa.app.panes;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.globe.GeoTiff;
import sa.app.globe.GlobePane;
import sa.app.maps.Elevation;
import sa.app.maps.ImageOverlays;
import sa.app.ui.PaneKit;
import sa.core.geo.GeoPoint;
import sa.core.geo.TerrainAnalysis;

/** Elevation Tools pane with HeatMap, Viewshed and Contours laid over the globe as pictures. */
public final class ElevationToolsPane {

    private static final int GRID = 256;

    private ElevationToolsPane() {
    }

    public static JComponent create(AppContext app) {
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("HeatMap", heatMap(app));
        tabs.addTab("Viewshed", viewshed(app));
        tabs.addTab("Contours", contours(app));
        return PaneKit.pane(null, tabs);
    }

    private static JComponent heatMap(AppContext app) {
        JCheckBox show = new JCheckBox("Show HeatMap");
        show.setOpaque(false);
        JSlider intensity = new JSlider(0, 100, 55);
        JSlider saturation = new JSlider(0, 100, 100);
        JSlider value = new JSlider(0, 100, 100);
        JLabel status = PaneKit.hint(" ");
        TerrainAnalysis.Grid[] grid = {null};
        ImageOverlays.Overlay[] shown = {null};
        // Colors the cached heights with the sliders and lays them over the view.
        Runnable paint = () -> {
            remove(app, shown);
            if (!show.isSelected() || grid[0] == null) {
                return;
            }
            int[] argb = TerrainAnalysis.heatMap(grid[0], intensity.getValue() / 100f, saturation.getValue() / 100f,
                value.getValue() / 100f);
            shown[0] = lay(app, "HeatMap", grid[0], argb);
            double[] r = TerrainAnalysis.range(grid[0]);
            status.setText(Double.isNaN(r[0]) ? "No heights here" : String.format(java.util.Locale.ROOT,
                "Blue %.0f m to red %.0f m", r[0], r[1]));
        };
        Runnable compute = () -> viewGrid(app, status, GRID * 3 / 2, g -> {
            grid[0] = g;
            paint.run();
        });
        show.addActionListener(e -> {
            if (show.isSelected() && grid[0] == null) {
                compute.run();
            } else {
                paint.run();
            }
        });
        for (JSlider s : new JSlider[] {intensity, saturation, value}) {
            s.setOpaque(false);
            s.addChangeListener(e -> {
                if (!s.getValueIsAdjusting()) {
                    paint.run();
                }
            });
        }
        JButton refresh = PaneKit.command("Use This View", "refresh", () -> {
            show.setSelected(true);
            compute.run();
        });
        JPanel p = PaneKit.column();
        p.add(PaneKit.stretch(new JComponent[] {show}, refresh));
        p.add(PaneKit.stretch(new JLabel("Intensity"), new JComponent[] {intensity}));
        p.add(PaneKit.stretch(new JLabel("Saturation"), new JComponent[] {saturation}));
        p.add(PaneKit.stretch(new JLabel("Value"), new JComponent[] {value}));
        p.add(status);
        return p;
    }

    private static JComponent viewshed(AppContext app) {
        JSpinner height = new JSpinner(new SpinnerNumberModel(2.0, 0.0, 10_000.0, 1.0));
        JSpinner radius = new JSpinner(new SpinnerNumberModel(3000.0, 100.0, 50_000.0, 500.0));
        JLabel status = PaneKit.hint("Pick where the observer stands.");
        ImageOverlays.Overlay[] shown = {null};
        JButton pick = PaneKit.command("Pick Observer", "ads_click", () -> {
            GlobePane g = app.activeGlobe();
            if (g == null) {
                return;
            }
            g.armPick("Click where the observer stands. Esc to cancel.", at -> {
                double r = ((Number) radius.getValue()).doubleValue();
                double h = ((Number) height.getValue()).doubleValue();
                double dLat = r / 111_320;
                double dLon = r / (111_320 * Math.max(0.01, Math.cos(Math.toRadians(at.latitude()))));
                GeoTiff.Bounds box = new GeoTiff.Bounds(at.longitude() - dLon, at.latitude() - dLat,
                    at.longitude() + dLon, at.latitude() + dLat);
                status.setText("Working out what can be seen...");
                grid(app, box, zoomForSpan(2 * r, at.latitude()), GRID, GRID, grid -> {
                    byte[] seen = TerrainAnalysis.viewshed(grid, at, h, r);
                    int[] argb = new int[seen.length];
                    int visible = 0;
                    int total = 0;
                    for (int i = 0; i < seen.length; i++) {
                        if (seen[i] == TerrainAnalysis.SEEN) {
                            argb[i] = 0x9900C853;
                            visible++;
                            total++;
                        } else if (seen[i] == TerrainAnalysis.HIDDEN) {
                            argb[i] = 0x99D50000;
                            total++;
                        }
                    }
                    remove(app, shown);
                    shown[0] = lay(app, "Viewshed", grid, argb);
                    status.setText(total == 0 ? "No heights here" : String.format(java.util.Locale.ROOT,
                        "%.0f%% of the area within %.0f m can be seen from %.0f m up", 100.0 * visible / total, r, h));
                }, status);
            });
        });
        JButton clear = PaneKit.command("Clear", "delete", () -> {
            remove(app, shown);
            status.setText("Pick where the observer stands.");
        });
        JPanel p = PaneKit.column();
        p.add(PaneKit.stretch(new JLabel("Observer height (m)"), new JComponent[] {height}));
        p.add(PaneKit.stretch(new JLabel("Radius (m)"), new JComponent[] {radius}));
        p.add(PaneKit.trailing(pick, clear));
        p.add(status);
        return p;
    }

    private static JComponent contours(AppContext app) {
        JSpinner interval = new JSpinner(new SpinnerNumberModel(20.0, 1.0, 1000.0, 5.0));
        JLabel status = PaneKit.hint(" ");
        ImageOverlays.Overlay[] shown = {null};
        JButton draw = PaneKit.command("Show Contours", "landscape_2", () -> viewGrid(app, status, GRID * 3, g -> {
            boolean[] lines = TerrainAnalysis.contours(g, ((Number) interval.getValue()).doubleValue());
            int[] argb = new int[lines.length];
            int n = 0;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i]) {
                    argb[i] = 0xE6FFB300;
                    n++;
                }
            }
            remove(app, shown);
            shown[0] = lay(app, "Contours", g, argb);
            status.setText(n == 0 ? "No contour crosses this view at that interval" : String.format(
                java.util.Locale.ROOT, "Contours every %.0f m over this view", ((Number) interval.getValue()).doubleValue()));
        }));
        JButton clear = PaneKit.command("Clear", "delete", () -> {
            remove(app, shown);
            status.setText(" ");
        });
        JPanel p = PaneKit.column();
        p.add(PaneKit.stretch(new JLabel("Interval (m)"), new JComponent[] {interval}));
        p.add(PaneKit.trailing(draw, clear));
        p.add(status);
        return p;
    }

    // Reads the heights over the focused globe's view.
    private static void viewGrid(AppContext app, JLabel status, int size, Consumer<TerrainAnalysis.Grid> done) {
        GlobePane g = app.activeGlobe();
        GlobePane.MapShot shot = g == null ? null : g.mapShot().orElse(null);
        GeoTiff.Bounds box = shot == null ? null : GeoTiff.visible(shot.camera()).orElse(null);
        if (box == null) {
            status.setText("Point the focused workspace at the ground first");
            return;
        }
        int zoom = Elevation.zoomFor(shot.camera().state().height());
        double aspect = (box.east() - box.west()) / Math.max(1e-9, box.north() - box.south());
        int w = aspect >= 1 ? size : Math.max(16, (int) (size * aspect));
        int h = aspect >= 1 ? Math.max(16, (int) (size / aspect)) : size;
        status.setText("Reading ground heights...");
        grid(app, box, zoom, w, h, done, status);
    }

    // Fills a grid of heights off the event thread and hands it back on it.
    private static void grid(AppContext app, GeoTiff.Bounds box, int zoom, int w, int h,
                             Consumer<TerrainAnalysis.Grid> done, JLabel status) {
        Thread.ofVirtual().name("elevation-grid").start(() -> {
            float[] m = new float[w * h];
            int known = 0;
            for (int row = 0; row < h; row++) {
                double lat = box.north() - (row + 0.5) * (box.north() - box.south()) / h;
                for (int col = 0; col < w; col++) {
                    double lon = box.west() + (col + 0.5) * (box.east() - box.west()) / w;
                    double v = app.elevation.heightAt(lat, lon, zoom);
                    m[row * w + col] = (float) v;
                    if (!Double.isNaN(v)) {
                        known++;
                    }
                }
            }
            int found = known;
            TerrainAnalysis.Grid grid = new TerrainAnalysis.Grid(box.west(), box.south(), box.east(), box.north(), w, h, m);
            SwingUtilities.invokeLater(() -> {
                if (found == 0) {
                    status.setText("No ground heights could be read here. Check the connection or load elevation files.");
                    return;
                }
                done.accept(grid);
            });
        });
    }

    // Zoom whose tile pixels are about the size of one grid cell across a span.
    private static int zoomForSpan(double spanMeters, double lat) {
        double perPixel = spanMeters / GRID;
        double z = Math.log(156_543.03 * Math.cos(Math.toRadians(lat)) / Math.max(1, perPixel)) / Math.log(2);
        return (int) Math.max(1, Math.min(14, Math.floor(z)));
    }

    private static ImageOverlays.Overlay lay(AppContext app, String name, TerrainAnalysis.Grid g, int[] argb) {
        BufferedImage img = new BufferedImage(g.width(), g.height(), BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, g.width(), g.height(), argb, 0, g.width());
        List<GeoPoint> corners = List.of(GeoPoint.of(g.north(), g.west()), GeoPoint.of(g.north(), g.east()),
            GeoPoint.of(g.south(), g.east()), GeoPoint.of(g.south(), g.west()));
        return app.imageOverlays.showGenerated(name, img, corners, 1f);
    }

    private static void remove(AppContext app, ImageOverlays.Overlay[] shown) {
        if (shown[0] != null) {
            app.imageOverlays.remove(shown[0]);
            shown[0] = null;
        }
    }
}
