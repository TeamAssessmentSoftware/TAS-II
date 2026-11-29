package sa.app.maps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import sa.app.AppContext;
import sa.app.globe.GlobePane;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.core.geo.GeoPoint;
import sa.core.geo.Homography;

/** Pictures laid on the map by their four corners, which the user can move, stretch and turn, as Maps ▸ Image. */
public final class ImageOverlays {

    public static final String SAVED = "image.overlays";
    public static final String PANE = "imageoverlay";
    // Pictures larger than this on a side are read at a reduced size.
    private static final int MAX_SIDE = 4096;
    private static final double RADIUS = 6378137.0;
    private static final double WORLD = 2 * Math.PI * RADIUS;

    // One size of a picture as premultiplied ARGB pixels in rows.
    private record Level(int[] pixels, int width, int height) {
    }

    /** One picture on the map, with its corners in picture order from the top left going clockwise. */
    public static final class Overlay {
        private final Path file;
        // The picture at full size and then at each half size down to one pixel.
        private final List<Level> levels;
        private volatile List<GeoPoint> corners;
        private volatile float opacity = 1f;
        private MapLayers.Layer layer;
        private String tileId;

        Overlay(Path file, BufferedImage picture, List<GeoPoint> corners) {
            this.file = file;
            this.levels = pyramid(picture);
            this.corners = List.copyOf(corners);
        }

        public String name() {
            return file.getFileName().toString();
        }

        public List<GeoPoint> corners() {
            return corners;
        }

        public float opacity() {
            return opacity;
        }

        public int width() {
            return levels.get(0).width();
        }

        public int height() {
            return levels.get(0).height();
        }

        @Override
        public String toString() {
            return name();
        }
    }

    private final AppContext app;
    private final List<Overlay> overlays = new CopyOnWriteArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private int serial;
    private boolean watching;

    public ImageOverlays(AppContext app) {
        this.app = app;
    }

    public List<Overlay> overlays() {
        return List.copyOf(overlays);
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }

    /** Asks for a picture, lays it over the focused workspace's view, or where its GeoTIFF tags put it, and opens the pane. */
    public void load(Component parent) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Overlay Image");
        fc.setFileFilter(new FileNameExtensionFilter("Pictures (.png, .jpg, .gif, .bmp, .tif)", "png", "jpg", "jpeg",
            "gif", "bmp", "tif", "tiff"));
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = fc.getSelectedFile().toPath();
        Thread.ofVirtual().name("overlay-read").start(() -> {
            try {
                BufferedImage picture = read(file);
                List<GeoPoint> placed = georeferenced(file);
                SwingUtilities.invokeLater(() -> {
                    List<GeoPoint> corners = placed != null ? placed : inView(picture.getWidth(), picture.getHeight());
                    if (corners == null) {
                        app.notify("Overlay Image: point the focused workspace at the ground first");
                        return;
                    }
                    Overlay o = new Overlay(file, picture, corners);
                    add(o);
                    save();
                    app.docks.setOpen(PANE, true);
                    app.notify("Laid " + o.name() + (placed != null ? " where its GeoTIFF tags place it" : " over the view")
                        + "; drag its corners in Image Overlay to fit it");
                });
            } catch (IOException | RuntimeException e) {
                SwingUtilities.invokeLater(() -> app.notify("Could not open " + file.getFileName() + ": " + e.getMessage()));
            }
        });
    }

    /** Lays the pictures saved from earlier runs back on the map. */
    public void restore() {
        String saved = app.settings.get(SAVED, "");
        if (saved.isBlank()) {
            return;
        }
        Thread.ofVirtual().name("overlay-restore").start(() -> {
            List<Overlay> read = new ArrayList<>();
            List<float[]> opacity = new ArrayList<>();
            try {
                for (JsonElement el : JsonParser.parseString(saved).getAsJsonArray()) {
                    JsonObject o = el.getAsJsonObject();
                    Path file = Path.of(o.get("file").getAsString());
                    List<GeoPoint> corners = new ArrayList<>();
                    for (JsonElement c : o.getAsJsonArray("corners")) {
                        corners.add(GeoPoint.of(c.getAsJsonArray().get(0).getAsDouble(),
                            c.getAsJsonArray().get(1).getAsDouble()));
                    }
                    try {
                        read.add(new Overlay(file, read(file), corners));
                        opacity.add(new float[] {o.has("opacity") ? o.get("opacity").getAsFloat() : 1f});
                    } catch (IOException e) {
                        SwingUtilities.invokeLater(() -> app.notify("Image overlay " + file.getFileName()
                            + " could not be opened: " + e.getMessage()));
                    }
                }
            } catch (RuntimeException e) {
                return;
            }
            SwingUtilities.invokeLater(() -> {
                for (int i = 0; i < read.size(); i++) {
                    read.get(i).opacity = opacity.get(i)[0];
                    add(read.get(i));
                }
            });
        });
    }

    private void add(Overlay o) {
        if (app.tiles == null) {
            app.notify("Image overlays need the local tile server, which did not start");
            return;
        }
        watch();
        overlays.add(o);
        show(o);
        fire();
    }

    // Serves the overlay at its current corners as a new layer, in the old layer's place in the stack.
    private void show(Overlay o) {
        String id = "ovl" + (++serial);
        String url = app.tiles.register(id, source(o));
        MapLayers.Layer fresh = app.layers.addCustom(new sa.engine.ImagerySource.UrlTemplate(o.name(), url, Map.of(), 0,
            maxZoom(o), 256, false, "", 0));
        if (fresh == null) {
            app.tiles.unregister(id);
            return;
        }
        fresh.setBounds(box(o.corners));
        MapLayers.Layer old = o.layer;
        String oldId = o.tileId;
        o.layer = fresh;
        o.tileId = id;
        if (old != null) {
            app.layers.replace(old, fresh);
            app.tiles.unregister(oldId);
        }
        if (o.opacity < 1f) {
            app.layers.setOpacityEverywhere(fresh, o.opacity);
        }
    }

    /** Moves a picture's corners and draws it again there, or refuses corners that would fold the picture over. */
    public boolean setCorners(Overlay o, List<GeoPoint> corners) {
        if (!convex(corners)) {
            app.notify("Image Overlay: keep the corners in order around the picture so it does not fold over");
            return false;
        }
        o.corners = List.copyOf(corners);
        show(o);
        save();
        fire();
        return true;
    }

    public void setOpacity(Overlay o, float opacity, boolean done) {
        o.opacity = opacity;
        if (o.layer != null) {
            app.layers.setOpacityEverywhere(o.layer, opacity);
        }
        if (done) {
            save();
        }
    }

    /** Takes a picture off the map. */
    public void remove(Overlay o) {
        overlays.remove(o);
        if (o.layer != null && app.layers.layers().contains(o.layer)) {
            app.layers.remove(o.layer);
        }
        if (o.tileId != null) {
            app.tiles.unregister(o.tileId);
        }
        save();
        fire();
    }

    // Forgets pictures whose layer was deleted in the Maps pane.
    private void watch() {
        if (watching) {
            return;
        }
        watching = true;
        app.layers.addListener(() -> SwingUtilities.invokeLater(() -> {
            List<MapLayers.Layer> now = app.layers.layers();
            boolean changed = false;
            for (Iterator<Overlay> it = overlays.iterator(); it.hasNext();) {
                Overlay o = it.next();
                if (o.layer != null && !now.contains(o.layer)) {
                    app.tiles.unregister(o.tileId);
                    overlays.remove(o);
                    changed = true;
                }
            }
            if (changed) {
                save();
                fire();
            }
        }));
    }

    private void save() {
        JsonArray all = new JsonArray();
        for (Overlay o : overlays) {
            JsonObject j = new JsonObject();
            j.addProperty("file", o.file.toString());
            JsonArray corners = new JsonArray();
            for (GeoPoint p : o.corners) {
                JsonArray c = new JsonArray();
                c.add(p.latitude());
                c.add(p.longitude());
                corners.add(c);
            }
            j.add("corners", corners);
            j.addProperty("opacity", o.opacity);
            all.add(j);
        }
        app.settings.set(SAVED, all.isEmpty() ? "" : all.toString());
    }

    /** Reads a picture, at a reduced size when it is very large. */
    static BufferedImage read(Path file) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(Files.newInputStream(file))) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) {
                throw new IOException("not a picture TAS II can read");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int side = Math.max(reader.getWidth(0), reader.getHeight(0));
                ImageReadParam p = reader.getDefaultReadParam();
                int step = (int) Math.ceil(side / (double) MAX_SIDE);
                if (step > 1) {
                    p.setSourceSubsampling(step, step, 0, 0);
                }
                return reader.read(0, p);
            } finally {
                reader.dispose();
            }
        }
    }

    // The corners a GeoTIFF's tags give, or null for a picture without them.
    private static List<GeoPoint> georeferenced(Path file) {
        String n = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!n.endsWith(".tif") && !n.endsWith(".tiff")) {
            return null;
        }
        try (ImageryFiles.GeoTiff t = new ImageryFiles.GeoTiff(file)) {
            return t.corners();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // Corners for a picture centered on the focused workspace and half as wide as the view, keeping its shape.
    private List<GeoPoint> inView(int width, int height) {
        GlobePane g = app.activeGlobe();
        if (g == null) {
            return null;
        }
        var center = g.groundAt(g.getWidth() / 2, g.getHeight() / 2);
        var left = g.groundAt(g.getWidth() / 4, g.getHeight() / 2);
        var right = g.groundAt(g.getWidth() * 3 / 4, g.getHeight() / 2);
        if (center.isEmpty()) {
            return null;
        }
        double across = left.isPresent() && right.isPresent()
            ? sa.core.geo.Geodesy.inverse(left.get(), right.get()).distanceMeters() : 2000;
        return rectangle(center.get(), Math.max(10, across), Math.max(10, across) * height / width);
    }

    /** North-up corners of a rectangle of a given size in meters around a point. */
    static List<GeoPoint> rectangle(GeoPoint center, double wide, double tall) {
        double dLat = tall / 2 / 111_320.0;
        double dLon = wide / 2 / (111_320.0 * Math.max(0.01, Math.cos(Math.toRadians(center.latitude()))));
        double lat = center.latitude();
        double lon = center.longitude();
        return List.of(GeoPoint.of(lat + dLat, lon - dLon), GeoPoint.of(lat + dLat, lon + dLon),
            GeoPoint.of(lat - dLat, lon + dLon), GeoPoint.of(lat - dLat, lon - dLon));
    }

    /** Turns corners about their middle by an angle in degrees, clockwise as seen from above. */
    static List<GeoPoint> turned(List<GeoPoint> corners, double degrees) {
        double cx = 0;
        double cy = 0;
        for (GeoPoint p : corners) {
            cx += mx(p.longitude()) / corners.size();
            cy += my(p.latitude()) / corners.size();
        }
        double a = Math.toRadians(-degrees);
        List<GeoPoint> out = new ArrayList<>();
        for (GeoPoint p : corners) {
            double x = mx(p.longitude()) - cx;
            double y = my(p.latitude()) - cy;
            double rx = x * Math.cos(a) - y * Math.sin(a) + cx;
            double ry = x * Math.sin(a) + y * Math.cos(a) + cy;
            out.add(GeoPoint.of(latOf(ry), Math.toDegrees(rx / RADIUS)));
        }
        return out;
    }

    // Draws the tiles for one overlay at its current corners.
    static TileServer.Source source(Overlay o) {
        List<GeoPoint> c = o.corners;
        double ox = mx(c.get(0).longitude());
        double oy = my(c.get(0).latitude());
        double[] quad = new double[8];
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            quad[2 * i] = mx(c.get(i).longitude()) - ox;
            quad[2 * i + 1] = my(c.get(i).latitude()) - oy;
            minX = Math.min(minX, quad[2 * i]);
            maxX = Math.max(maxX, quad[2 * i]);
            minY = Math.min(minY, quad[2 * i + 1]);
            maxY = Math.max(maxY, quad[2 * i + 1]);
        }
        int w = o.image.getWidth();
        int h = o.image.getHeight();
        Homography toPicture = Homography.fromQuads(quad, new double[] {0, 0, w, 0, w, h, 0, h});
        double side = Math.signum(toPicture.scale((quad[0] + quad[2] + quad[4] + quad[6]) / 4,
            (quad[1] + quad[3] + quad[5] + quad[7]) / 4));
        double[] box = {minX + ox, minY + oy, maxX + ox, maxY + oy};
        int[] px = o.pixels;
        return (z, x, y) -> {
            double size = WORLD / (1L << z);
            double west = -WORLD / 2 + x * size;
            double north = WORLD / 2 - y * size;
            if (west > box[2] || west + size < box[0] || north < box[1] || north - size > box[3]) {
                return null;
            }
            BufferedImage out = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
            int[] dst = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
            double step = size / 256;
            boolean any = false;
            for (int row = 0; row < 256; row++) {
                double ty = north - (row + 0.5) * step - oy;
                for (int col = 0; col < 256; col++) {
                    double tx = west + (col + 0.5) * step - ox;
                    if (toPicture.scale(tx, ty) * side <= 0) {
                        continue;
                    }
                    double[] uv = toPicture.map(tx, ty);
                    int argb = sample(px, w, h, uv[0], uv[1]);
                    if (argb != 0) {
                        dst[row * 256 + col] = argb;
                        any = true;
                    }
                }
            }
            return any ? out : null;
        };
    }

    // The picture's color at a point between pixel centers, blended from the four nearest, or clear outside it.
    private static int sample(int[] px, int w, int h, double u, double v) {
        if (u < 0 || v < 0 || u >= w || v >= h) {
            return 0;
        }
        double fx = u - 0.5;
        double fy = v - 0.5;
        int x0 = (int) Math.floor(fx);
        int y0 = (int) Math.floor(fy);
        double ax = fx - x0;
        double ay = fy - y0;
        int x1 = Math.min(w - 1, x0 + 1);
        int y1 = Math.min(h - 1, y0 + 1);
        x0 = Math.max(0, x0);
        y0 = Math.max(0, y0);
        int p00 = px[y0 * w + x0];
        int p10 = px[y0 * w + x1];
        int p01 = px[y1 * w + x0];
        int p11 = px[y1 * w + x1];
        int out = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            double top = ((p00 >>> shift) & 255) * (1 - ax) + ((p10 >>> shift) & 255) * ax;
            double bottom = ((p01 >>> shift) & 255) * (1 - ax) + ((p11 >>> shift) & 255) * ax;
            out |= ((int) Math.round(top * (1 - ay) + bottom * ay) & 255) << shift;
        }
        return out;
    }

    // The finest zoom worth serving, one level past the picture's own pixel size.
    private static int maxZoom(Overlay o) {
        List<GeoPoint> c = o.corners;
        double across = Math.hypot(mx(c.get(2).longitude()) - mx(c.get(0).longitude()),
            my(c.get(2).latitude()) - my(c.get(0).latitude()));
        double perPixel = across / Math.hypot(o.image.getWidth(), o.image.getHeight());
        double z = Math.log(WORLD / 256 / Math.max(0.01, perPixel)) / Math.log(2);
        return (int) Math.max(1, Math.min(22, Math.ceil(z) + 1));
    }

    private static double[] box(List<GeoPoint> c) {
        return new double[] {c.stream().mapToDouble(GeoPoint::longitude).min().orElse(0),
            c.stream().mapToDouble(GeoPoint::latitude).min().orElse(0),
            c.stream().mapToDouble(GeoPoint::longitude).max().orElse(0),
            c.stream().mapToDouble(GeoPoint::latitude).max().orElse(0)};
    }

    private static double mx(double lon) {
        return Math.toRadians(lon) * RADIUS;
    }

    private static double my(double lat) {
        double clamped = Math.max(-85.06, Math.min(85.06, lat));
        return Math.log(Math.tan(Math.PI / 4 + Math.toRadians(clamped) / 2)) * RADIUS;
    }

    private static double latOf(double y) {
        return Math.toDegrees(2 * Math.atan(Math.exp(y / RADIUS)) - Math.PI / 2);
    }

    private static BufferedImage argb(BufferedImage in) {
        if (in.getType() == BufferedImage.TYPE_INT_ARGB) {
            return in;
        }
        BufferedImage out = new BufferedImage(in.getWidth(), in.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(in, 0, 0, null);
        g.dispose();
        return out;
    }

    /** The Image Overlay pane, listing the pictures on the map with their opacity and placing tools. */
    public JComponent pane(Component parent) {
        DefaultListModel<Overlay> model = new DefaultListModel<>();
        JList<Overlay> list = new JList<>(model);
        JSlider opacity = new JSlider(0, 100, 100);
        JToggleButton adjust = new JToggleButton("Adjust", Icons.get("open_with", 16));
        adjust.setToolTipText("Drag a corner to stretch the picture, or inside it to move it");
        GlobePane.HandleEditor[] editor = new GlobePane.HandleEditor[1];
        GlobePane[] editing = new GlobePane[1];
        Overlay[] edited = new Overlay[1];
        boolean[] reloading = new boolean[1];
        Runnable stopEditing = () -> {
            if (editing[0] != null && editing[0].isEditing(editor[0])) {
                editing[0].cancelInteraction();
            }
            editing[0] = null;
            edited[0] = null;
            adjust.setSelected(false);
        };
        // Rebuilds the list only when pictures came or went, keeping the selection and any editing in progress.
        Runnable reload = () -> {
            if (java.util.Collections.list(model.elements()).equals(overlays)) {
                return;
            }
            Overlay keep = list.getSelectedValue();
            reloading[0] = true;
            try {
                model.clear();
                overlays.forEach(model::addElement);
                if (keep != null && overlays.contains(keep)) {
                    list.setSelectedValue(keep, true);
                } else if (!model.isEmpty()) {
                    list.setSelectedIndex(model.size() - 1);
                }
            } finally {
                reloading[0] = false;
            }
            if (edited[0] != null && !overlays.contains(edited[0])) {
                stopEditing.run();
            }
        };
        addListener(() -> SwingUtilities.invokeLater(reload));
        list.addListSelectionListener(e -> {
            Overlay o = list.getSelectedValue();
            if (o != null) {
                opacity.setValue(Math.round(o.opacity * 100));
            }
            if (!e.getValueIsAdjusting() && !reloading[0] && o != edited[0] && edited[0] != null) {
                stopEditing.run();
            }
        });
        opacity.addChangeListener(e -> {
            Overlay o = list.getSelectedValue();
            if (o != null) {
                setOpacity(o, opacity.getValue() / 100f, !opacity.getValueIsAdjusting());
            }
        });
        adjust.addActionListener(e -> {
            Overlay o = list.getSelectedValue();
            GlobePane g = app.activeGlobe();
            if (!adjust.isSelected() || o == null || g == null) {
                stopEditing.run();
                return;
            }
            editor[0] = new GlobePane.HandleEditor() {
                @Override
                public void moved(List<GeoPoint> handles) {
                }

                @Override
                public void released(List<GeoPoint> handles) {
                    setCorners(o, handles);
                }
            };
            editing[0] = g;
            edited[0] = o;
            GlobePane.HandleEditor mine = editor[0];
            g.editHandles("Drag a corner to stretch " + o.name() + ", or inside it to move it. Esc when done.",
                o.corners, mine, () -> SwingUtilities.invokeLater(() -> {
                    if (editor[0] == mine) {
                        adjust.setSelected(false);
                        edited[0] = null;
                        editing[0] = null;
                    }
                }));
        });
        java.util.function.Consumer<List<GeoPoint>> place = corners -> {
            Overlay o = list.getSelectedValue();
            if (o == null) {
                return;
            }
            setCorners(o, corners);
            if (editing[0] != null) {
                editing[0].setHandles(o.corners);
            }
        };
        JButton left = PaneKit.tool("rotate_left", "Turn Left", "Turn the picture 15 degrees to the left", () -> {
            Overlay o = list.getSelectedValue();
            if (o != null) {
                place.accept(turned(o.corners, -15));
            }
        });
        JButton right = PaneKit.tool("rotate_right", "Turn Right", "Turn the picture 15 degrees to the right", () -> {
            Overlay o = list.getSelectedValue();
            if (o != null) {
                place.accept(turned(o.corners, 15));
            }
        });
        JButton fit = PaneKit.tool("zoom_out_map", "Fit to View", "Lay the picture north up over the middle of the view",
            () -> {
                Overlay o = list.getSelectedValue();
                List<GeoPoint> c = o == null ? null : inView(o.width(), o.height());
                if (c != null) {
                    place.accept(c);
                }
            });
        JButton goTo = PaneKit.tool("travel_explore", "Go To", "Fly to the picture", () -> {
            Overlay o = list.getSelectedValue();
            if (o != null && app.activeGlobe() != null) {
                app.activeGlobe().flyToArea(box(o.corners));
            }
        });
        JButton add = PaneKit.tool("image", "Add", "Lay another picture on the map", () -> load(parent));
        JButton delete = PaneKit.tool("delete", "Remove", "Take the picture off the map", () -> {
            Overlay o = list.getSelectedValue();
            if (o != null) {
                stopEditing.run();
                remove(o);
            }
        });
        reload.run();
        JPanel top = PaneKit.column();
        top.add(PaneKit.toolbar(add, goTo, delete));
        top.add(PaneKit.toolbar(left, right, fit));
        top.add(PaneKit.row(adjust));
        top.add(PaneKit.row(new JLabel("Opacity"), opacity));
        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        page.add(top, BorderLayout.NORTH);
        page.add(new JScrollPane(list), BorderLayout.CENTER);
        page.add(PaneKit.hint("Pictures lie on the map under the drawn items and can be stacked with the other maps in the"
            + " Maps pane."), BorderLayout.SOUTH);
        return page;
    }
}
