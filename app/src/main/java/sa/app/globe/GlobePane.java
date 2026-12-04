package sa.app.globe;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import sa.app.model.Drawings;
import sa.app.model.MapItem;
import sa.app.model.MapItemStore;
import sa.app.model.Self;
import sa.app.ui.Palette;
import sa.app.ui.Theme;
import sa.core.coord.CoordFormat;
import sa.core.geo.Geodesy;
import sa.core.geo.GeoPoint;
import sa.core.gnss.GnssFix;
import sa.engine.Camera;
import sa.engine.CameraState;
import sa.engine.Frame;
import sa.engine.GlobeView;

/** One globe on screen with its navigation controls, readouts and input handling. */
public final class GlobePane extends JComponent implements sa.app.ui.Touch.Pinchable {

    public interface PointerListener {
        void pointer(Optional<GeoPoint> where);
    }

    /** Hears corner handles being dragged on the map, all at once when the whole shape is moved. */
    public interface HandleEditor {
        void moved(List<GeoPoint> handles);

        void released(List<GeoPoint> handles);
    }

    /** Receives radial menu choices. */
    public interface RadialHandler {
        void act(String action, MapItem item, GlobePane globe);

        /** Whether an item has alarms the menu can clear. */
        default boolean hasAlarms(MapItem item) {
            return false;
        }
    }

    private static final int HOLD_MS = 600;
    // The open project's banner text and color, shared by every workspace.
    private static volatile String projectBanner;
    private static volatile Color projectBannerColor;
    // Width in pixels of the cyan frame around the focused workspace.
    private static final int ACTIVE_BORDER = 2;
    // How far in pixels a click may land from a drawn line and still pick it.
    private static final int LINE_REACH = 8;
    private static final int TOUCH_SLOP = 8;

    private final GlobeView view;
    private final String failure;
    private final CameraController controller;
    private CameraController.Ground surface;
    private final PlaceNames names = new PlaceNames(this::repaint);
    private final MapItemStore store;
    private final Self self;
    private final Drawings drawings;
    private final List<PointerListener> pointerListeners = new ArrayList<>();
    private final List<Hit> hits = new ArrayList<>();
    private volatile Frame frame;
    private CoordFormat format = CoordFormat.MGRS;
    private RadialHandler radialHandler = (a, i, g) -> { };
    private RadialMenu radial;
    private MapItem radialItem;
    private boolean active;
    private Optional<GeoPoint> pointer = Optional.empty();

    // One-shot pick or a drawing in progress.
    private Consumer<GeoPoint> pick;
    private Runnable fullscreenHandler;
    private boolean fullscreen;
    private sa.app.maps.Elevation elevation;
    // Set while a tool waits for an item click.
    private Consumer<MapItem> pickItem;
    private String banner;
    private Drawings.Kind drawKind;
    private boolean freehand;
    private final List<GeoPoint> drawPoints = new ArrayList<>();
    // Whether opening a radial menu first moves the clicked spot to the middle of the globe.
    private static volatile boolean centerOnClick = true;
    // Where a press-and-drag shape started, and whether a drag is drawing it.
    private GeoPoint rubberFrom;
    private boolean rubber;
    private Consumer<List<GeoPoint>> drawDone;
    // Runs when the active tool is stopped rather than finished.
    private Runnable drawStop;
    // Corner handles being edited, the editor told about them, and the handle held, or MOVE_ALL for the whole shape.
    private List<GeoPoint> handles;
    private HandleEditor handleEditor;
    private int heldHandle = NO_HANDLE;
    private GeoPoint heldFrom;
    private static final int NO_HANDLE = -1;
    private static final int MOVE_ALL = -2;
    private static final int HANDLE_REACH = 12;

    // Gesture state.
    private Point pressAt;
    private Point lastDrag;
    private boolean orbiting;
    private boolean moved;
    private GeoPoint radialPoint;
    private Timer holdTimer;
    private boolean tiltDrag;

    private record Hit(Rectangle box, String uid) {
    }


    private final Mouse mouse = new Mouse();
    // The keyboard points at the middle of the map.
    private boolean keyAim;

    public GlobePane(GlobeView view, String failure, MapItemStore store, Self self, Drawings drawings) {
        this.view = view;
        this.failure = failure;
        this.store = store;
        this.self = self;
        this.drawings = drawings;
        this.controller = view == null ? null : new CameraController(view);
        setOpaque(true);
        setFocusable(true);
        setPreferredSize(new Dimension(640, 480));
        setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        if (view != null) {
            view.addFrameListener(f -> {
                frame = f;
                repaint();
            });
            addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    view.setPixelScale(pixelScale());
                    view.resize(Math.max(1, getWidth()), Math.max(1, getHeight()));
                }
            });
            // A move to a screen with another scale changes how many pixels the globe needs.
            addPropertyChangeListener("graphicsConfiguration", e -> view.setPixelScale(pixelScale()));
        }
        store.addListener((item, removed) -> repaint());
        drawings.addListener(this::repaint);
        Widgets.addListener(this::repaint);
        if (view != null) {
            view.setAtmosphere(Widgets.on(Widgets.Tool.ATMOSPHERE));
            Widgets.addListener(() -> view.setAtmosphere(Widgets.on(Widgets.Tool.ATMOSPHERE)));
        }
        self.addListener(() -> SwingUtilities.invokeLater(this::repaint));
        Mouse m = mouse;
        addMouseListener(m);
        addMouseMotionListener(m);
        addMouseWheelListener(m);
        bindKeys();
    }

    // Device pixels per logical pixel on the screen showing this pane.
    private double pixelScale() {
        java.awt.GraphicsConfiguration gc = getGraphicsConfiguration();
        return gc == null ? 1 : Math.max(1, gc.getDefaultTransform().getScaleX());
    }

    /** Sets the ground height source that puts map items on the terrain. */
    public void setSurface(CameraController.Ground surface) {
        this.surface = surface;
    }

    public CameraController controller() {
        return controller;
    }

    /** Flies straight down over a box given as west, south, east and north in degrees, high enough to see it all. */
    public void flyToArea(double[] box) {
        if (controller == null || box == null || box.length < 4) {
            return;
        }
        double lat = (box[1] + box[3]) / 2;
        double wide = (box[2] - box[0]) * 111_320.0 * Math.cos(Math.toRadians(lat));
        double tall = (box[3] - box[1]) * 111_320.0;
        double height = Math.max(800, Math.min(15_000_000, Math.max(wide, tall) * 1.3));
        controller.flyTo(sa.engine.CameraState.lookingDown(lat, (box[0] + box[2]) / 2, height), 1200);
    }

    public GlobeView view() {
        return view;
    }

    public void setCoordFormat(CoordFormat f) {
        format = f;
        repaint();
    }

    public void addPointerListener(PointerListener l) {
        pointerListeners.add(l);
    }

    public void setRadialHandler(RadialHandler h) {
        radialHandler = h;
    }

    public void setActive(boolean on) {
        active = on;
        repaint();
    }

    /** Arms a one-shot map click with a prompt banner. */
    public void armPick(String prompt, Consumer<GeoPoint> onPick) {
        armPick(prompt, onPick, null);
    }

    /** Arms a one-shot map click, and runs onStop if the tool is stopped before the click. */
    public void armPick(String prompt, Consumer<GeoPoint> onPick, Runnable onStop) {
        cancelInteraction();
        drawStop = onStop;
        pick = onPick;
        banner = prompt;
        requestFocusInWindow();
        repaint();
    }

    /** Waits for a click on an item and passes it on. */
    public void armPickItem(String prompt, Consumer<MapItem> onPick) {
        cancelInteraction();
        pickItem = onPick;
        banner = prompt;
        requestFocusInWindow();
        repaint();
    }

    /** Starts drawing a shape and passes its points on when finished. */
    public void armDraw(Drawings.Kind kind, boolean freehandStroke, String prompt, Consumer<List<GeoPoint>> done) {
        armDraw(kind, freehandStroke, prompt, done, null);
    }

    /** Starts drawing a shape, and runs onStop if the tool is stopped instead of finishing. */
    public void armDraw(Drawings.Kind kind, boolean freehandStroke, String prompt, Consumer<List<GeoPoint>> done,
                        Runnable onStop) {
        cancelInteraction();
        drawKind = kind;
        freehand = freehandStroke;
        drawDone = done;
        drawStop = onStop;
        banner = prompt;
        requestFocusInWindow();
        repaint();
    }

    /** Shows draggable corner handles joined in order, which also move together when dragged inside. */
    public void editHandles(String prompt, List<GeoPoint> points, HandleEditor editor, Runnable onStop) {
        cancelInteraction();
        handles = new ArrayList<>(points);
        handleEditor = editor;
        drawStop = onStop;
        banner = prompt;
        requestFocusInWindow();
        repaint();
    }

    /** Moves the handles being edited, such as after the shape was changed from a pane. */
    public void setHandles(List<GeoPoint> points) {
        if (handles != null) {
            handles = new ArrayList<>(points);
            repaint();
        }
    }

    /** The ground under a point on this globe's screen. */
    public Optional<GeoPoint> groundAt(int x, int y) {
        return geoAt(x, y);
    }

    /** Whether this exact editor's handles are showing. */
    public boolean isEditing(HandleEditor editor) {
        return editor != null && handleEditor == editor;
    }

    public void cancelPick() {
        cancelInteraction();
    }

    public void cancelInteraction() {
        Runnable stop = drawStop;
        drawStop = null;
        pick = null;
        pickItem = null;
        drawKind = null;
        drawDone = null;
        drawPoints.clear();
        rubberFrom = null;
        rubber = false;
        handles = null;
        handleEditor = null;
        heldHandle = NO_HANDLE;
        heldFrom = null;
        banner = null;
        radial = null;
        repaint();
        if (stop != null) {
            stop.run();
        }
    }

    /** Sets the project's banner for every workspace, or clears it with blank text. */
    public static void setProjectBanner(String text, Color color) {
        projectBanner = text == null || text.isBlank() || color == null ? null : text.strip();
        projectBannerColor = color;
    }

    // Draws the project banner as a strip across the top and bottom, in black or white for contrast.
    private void drawBanner(Graphics2D g) {
        String text = projectBanner;
        Color color = projectBannerColor;
        if (text == null || color == null) {
            return;
        }
        g.setFont(getFont().deriveFont(Font.BOLD, Theme.size(12f)));
        FontMetrics fm = g.getFontMetrics();
        int h = fm.getHeight() + 4;
        double light = (0.299 * color.getRed() + 0.587 * color.getGreen() + 0.114 * color.getBlue()) / 255;
        for (int y : new int[] {0, getHeight() - h}) {
            g.setColor(color);
            g.fillRect(0, y, getWidth(), h);
            g.setColor(light > 0.6 ? Color.BLACK : Color.WHITE);
            g.drawString(text, (getWidth() - fm.stringWidth(text)) / 2, y + 2 + fm.getAscent());
        }
    }

    /** Whether this exact map click handler is the one waiting for the next click. */
    public boolean isArmed(Consumer<GeoPoint> onPick) {
        return onPick != null && pick == onPick;
    }

    /** Whether this exact drawing handler is the one in use. */
    public boolean isDrawArmed(Consumer<List<GeoPoint>> done) {
        return done != null && drawDone == done;
    }

    public boolean isDrawing() {
        return drawKind != null;
    }

    public Optional<Geodesy.Inverse> fromSelf(GeoPoint to) {
        GeoPoint me = self.position();
        return me == null ? Optional.empty() : Optional.of(Geodesy.inverse(me, to));
    }

    /** Map picture with its items and the camera it was drawn from, without on-screen controls. */
    public record MapShot(java.awt.image.BufferedImage image, Camera camera) {
    }

    /** Draws the last frame with shapes and items only, or empty before the first frame. */
    public Optional<MapShot> mapShot() {
        Frame f = frame;
        if (f == null) {
            return Optional.empty();
        }
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(Math.max(1, getWidth()),
            Math.max(1, getHeight()), java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        view.beginPaint(f);
        try {
            g.drawImage(f.image(), 0, 0, getWidth(), getHeight(), null);
        } finally {
            view.endPaint();
        }
        drawNames(g, f.camera());
        drawShapes(g, new Surface(f.camera(), surface));
        drawItems(g, new Surface(f.camera(), surface));
        g.dispose();
        return Optional.of(new MapShot(img, f.camera()));
    }

    // Painting.

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x0B0D11));
        g.fillRect(0, 0, getWidth(), getHeight());
        Frame f = frame;
        if (f != null) {
            view.beginPaint(f);
            try {
                g.drawImage(f.image(), 0, 0, getWidth(), getHeight(), null);
            } finally {
                view.endPaint();
            }
            drawNames(g, f.camera());
            drawGrids(g, new Surface(f.camera(), surface));
            drawShapes(g, new Surface(f.camera(), surface));
            drawItems(g, new Surface(f.camera(), surface));
            drawHandles(g, new Surface(f.camera(), surface));
            if (Widgets.on(Widgets.Widget.MAP_SCALE)) {
                drawScale(g, f.camera());
            }
        } else {
            g.setColor(Theme.palette().textDim());
            g.setFont(getFont().deriveFont(Theme.size(14f)));
            String msg = failure != null ? "Globe unavailable: " + failure : "Loading Globe";
            centerd(g, msg, getWidth() / 2, getHeight() / 2);
        }
        if (Widgets.on(Widgets.Widget.CURSOR_READOUT)) {
            drawReadout(g);
        }
        if (view != null) {
            Graphics2D nav = (Graphics2D) g.create();
            nav.scale(NAV_SCALE, NAV_SCALE);
            drawNav(nav);
            nav.dispose();
        }
        if (Widgets.on(Widgets.Widget.POSITION_OVERLAY)) {
            drawPositionOverlay(g);
        }
        if (banner != null) {
            drawBanner(g, banner);
        }
        if (keyAim && isFocusOwner() && radial == null) {
            drawAim(g);
        }
        if (radial != null) {
            radial.paint(g, this);
        }
        drawBanner(g);
        if (active) {
            // Filled edges stay crisp where an antialiased stroke would blur across pixels.
            int w = getWidth();
            int h = getHeight();
            g.setColor(new Color(0x00E5FF));
            g.fillRect(0, 0, w, ACTIVE_BORDER);
            g.fillRect(0, h - ACTIVE_BORDER, w, ACTIVE_BORDER);
            g.fillRect(0, 0, ACTIVE_BORDER, h);
            g.fillRect(w - ACTIVE_BORDER, 0, ACTIVE_BORDER, h);
        }
        g.dispose();
    }

    private void drawNames(Graphics2D g, Camera cam) {
        if (Widgets.on(Widgets.Tool.PLACE_NAMES)) {
            names.paint(g, new Surface(cam, surface), getWidth(), getHeight());
        }
    }

    // Draws whichever grid overlays are switched on.
    private void drawGrids(Graphics2D g, Surface s) {
        boolean latLon = Widgets.on(Widgets.Tool.LAT_LON_GRID);
        boolean gars = Widgets.on(Widgets.Tool.GARS_GRID);
        boolean mgrs = Widgets.on(Widgets.Tool.MGRS_GRID);
        if (!latLon && !gars && !mgrs) {
            return;
        }
        Graphics2D gg = (Graphics2D) g.create();
        gg.setFont(getFont());
        Grids.view(s).ifPresent(v -> {
            if (latLon) {
                Grids.latLon(gg, s, v);
            }
            if (gars) {
                Grids.gars(gg, s, v);
            }
            if (mgrs) {
                Grids.mgrs(gg, s, v);
            }
        });
        gg.dispose();
    }

    // Draws the edited shape's outline and a square at each corner.
    private void drawHandles(Graphics2D g, Surface cam) {
        List<GeoPoint> h = handles;
        if (h == null || h.isEmpty()) {
            return;
        }
        List<Point2D.Double> at = new ArrayList<>();
        for (GeoPoint p : h) {
            cam.project(p).ifPresent(at::add);
        }
        if (at.size() != h.size()) {
            return;
        }
        Path2D.Double outline = new Path2D.Double();
        outline.moveTo(at.get(0).x, at.get(0).y);
        for (int i = 1; i < at.size(); i++) {
            outline.lineTo(at.get(i).x, at.get(i).y);
        }
        outline.closePath();
        g.setStroke(new BasicStroke(3f));
        g.setColor(new Color(0, 0, 0, 140));
        g.draw(outline);
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {6f, 4f}, 0f));
        g.setColor(new Color(0x00E5FF));
        g.draw(outline);
        g.setStroke(new BasicStroke(1.5f));
        for (int i = 0; i < at.size(); i++) {
            Point2D.Double p = at.get(i);
            g.setColor(i == heldHandle ? new Color(0x00E5FF) : Color.WHITE);
            g.fillRect((int) p.x - 5, (int) p.y - 5, 10, 10);
            g.setColor(Color.BLACK);
            g.drawRect((int) p.x - 5, (int) p.y - 5, 10, 10);
        }
    }

    // The handle near a screen point, MOVE_ALL inside the edited shape, or NO_HANDLE.
    private int handleAt(Point p) {
        Frame f = frame;
        List<GeoPoint> h = handles;
        if (f == null || h == null) {
            return NO_HANDLE;
        }
        Surface cam = new Surface(f.camera(), surface);
        Path2D.Double outline = new Path2D.Double();
        int best = NO_HANDLE;
        double bestDistance = HANDLE_REACH;
        for (int i = 0; i < h.size(); i++) {
            Optional<Point2D.Double> s = cam.project(h.get(i));
            if (s.isEmpty()) {
                return NO_HANDLE;
            }
            if (i == 0) {
                outline.moveTo(s.get().x, s.get().y);
            } else {
                outline.lineTo(s.get().x, s.get().y);
            }
            double d = s.get().distance(p);
            if (d <= bestDistance) {
                best = i;
                bestDistance = d;
            }
        }
        outline.closePath();
        return best != NO_HANDLE ? best : outline.contains(p) ? MOVE_ALL : NO_HANDLE;
    }

    private void drawShapes(Graphics2D g, Surface cam) {
        g.setFont(getFont().deriveFont(Font.BOLD, Theme.size(12f)));
        // Received shapes go under everything else.
        String selectedUid = store.selected().map(MapItem::uid).orElse(null);
        for (MapItem item : store.all()) {
            if (item.shape().isPresent() && !store.isHidden(item.uid())) {
                ItemGraphics.drawShape(g, cam, item, item.shape().get(), item.uid().equals(selectedUid));
            }
        }
        for (Drawings.Shape s : drawings.all()) {
            drawShape(g, cam, s.kind(), s.points(), s.color(), s.title(), false);
        }
        // Breadcrumb trails under the items.
        for (sa.app.model.Tracks.Track t : drawings.tracks.all()) {
            boolean mine = t.uid().equals(self.uid());
            g.setStroke(new BasicStroke(mine ? deviceTrackWidth : trackWidth, BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
            g.setColor(mine ? deviceTrackColor : trackColor);
            List<GeoPoint> line = new ArrayList<>(t.fixes().size());
            t.fixes().forEach(f -> line.add(f.point()));
            Path2D.Double path = line.size() < 2 ? null : ItemGraphics.project(cam, line);
            if (path != null) {
                g.draw(path);
            }
        }
        // Replayed positions with their names during playback.
        if (drawings.playback.cursor() != null) {
            g.setFont(getFont().deriveFont(Font.BOLD, Theme.size(12f)));
            for (sa.app.model.Playback.Ghost ghost : drawings.playback.at(drawings.playback.cursor())) {
                cam.project(ghost.point()).ifPresent(s -> {
                    g.setColor(new Color(0xFF, 0x98, 0x00));
                    g.fill(new java.awt.geom.Ellipse2D.Double(s.x - 7, s.y - 7, 14, 14));
                    g.setColor(Color.BLACK);
                    g.draw(new java.awt.geom.Ellipse2D.Double(s.x - 7, s.y - 7, 14, 14));
                    tag(g, ghost.title(), s.x, s.y + 20);
                });
            }
        }
        // Bloodhound line between its two ends.
        drawings.bloodhound().ifPresent(b -> {
            GeoPoint from = b.fromUid() == null ? self.position()
                : store.get(b.fromUid()).map(MapItem::position).orElse(null);
            GeoPoint to = store.get(b.toUid()).map(MapItem::position).orElse(null);
            if (from != null && to != null) {
                ItemGraphics.drawBloodhound(g, cam, from, to);
            }
        });
        if (drawKind != null && !drawPoints.isEmpty()) {
            List<GeoPoint> pts = new ArrayList<>(drawPoints);
            pointer.ifPresent(p -> {
                if (rubber) {
                    pts.clear();
                    pts.addAll(rubberPoints(drawKind, rubberFrom, p));
                } else if (!freehand) {
                    pts.add(p);
                }
            });
            drawShape(g, cam, drawKind, pts, Theme.palette().accentBold(), null, true);
        }
    }

    private void drawShape(Graphics2D g, Surface cam, Drawings.Kind kind, List<GeoPoint> pts, Color color, String title,
                           boolean preview) {
        if (pts.isEmpty()) {
            return;
        }
        List<GeoPoint> outline = Shapes.outline(kind, pts);
        Path2D.Double path = new Path2D.Double();
        boolean penDown = false;
        for (GeoPoint p : outline) {
            Optional<Point2D.Double> s = cam.project(p);
            if (s.isEmpty()) {
                penDown = false;
                continue;
            }
            if (penDown) {
                path.lineTo(s.get().x, s.get().y);
            } else {
                path.moveTo(s.get().x, s.get().y);
                penDown = true;
            }
        }
        float width = kind == Drawings.Kind.MEASURE ? 2.5f : 3f;
        g.setStroke(new BasicStroke(width + 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0, 0, 0, 140));
        g.draw(path);
        float[] dash = preview ? new float[] {8, 6} : null;
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10, dash, 0));
        g.setColor(color);
        g.draw(path);
        if ((kind == Drawings.Kind.ARROW || kind == Drawings.Kind.MEASURE) && pts.size() >= 2) {
            arrowHead(g, cam, pts.get(pts.size() - 2), pts.get(pts.size() - 1), color);
        }
        if (kind == Drawings.Kind.BULLSEYE && pts.size() >= 2) {
            drawBullseye(g, cam, pts.get(0), Geodesy.inverse(pts.get(0), pts.get(1)).distanceMeters(), color, width);
        }
        String label = Shapes.label(kind, pts, title);
        if (label != null) {
            GeoPoint at = Shapes.labelAnchor(kind, pts);
            cam.project(at).ifPresent(s -> tag(g, label, s.x, s.y - 10));
        }
    }

    // Draws a bullseye's spokes and north arrow while it is being drawn.
    private void drawBullseye(Graphics2D g, Surface cam, GeoPoint center, double radius, Color color, float width) {
        g.setStroke(new BasicStroke(width / 2));
        g.setColor(color);
        for (List<GeoPoint> line : ItemGraphics.bullseyeLines(center, radius)) {
            Path2D.Double path = ItemGraphics.project(cam, line);
            if (path != null) {
                g.draw(path);
            }
        }
    }

    private void arrowHead(Graphics2D g, Surface cam, GeoPoint from, GeoPoint to, Color color) {
        Optional<Point2D.Double> a = cam.project(from);
        Optional<Point2D.Double> b = cam.project(to);
        if (a.isEmpty() || b.isEmpty()) {
            return;
        }
        double ang = Math.atan2(b.get().y - a.get().y, b.get().x - a.get().x);
        Path2D.Double head = new Path2D.Double();
        head.moveTo(b.get().x, b.get().y);
        head.lineTo(b.get().x - 16 * Math.cos(ang - 0.4), b.get().y - 16 * Math.sin(ang - 0.4));
        head.lineTo(b.get().x - 16 * Math.cos(ang + 0.4), b.get().y - 16 * Math.sin(ang + 0.4));
        head.closePath();
        g.setColor(color);
        g.fill(head);
    }

    private void drawItems(Graphics2D g, Surface cam) {
        hits.clear();
        Instant now = Instant.now();
        g.setFont(getFont().deriveFont(Font.BOLD, Theme.size(12f)));
        for (MapItem item : store.all()) {
            if (store.isHidden(item.uid())) {
                continue;
            }
            // Point items give way to their replayed positions during playback.
            if (drawings.playback.cursor() != null && item.shape().isEmpty()) {
                continue;
            }
            // Shapes only get a click target here, since drawShapes draws them.
            if (item.shape().isPresent()) {
                cam.project(item.shape().get().center()).ifPresent(c ->
                    hits.add(new Hit(new Rectangle((int) c.x - 18, (int) c.y - 18, 36, 36), item.uid())));
                continue;
            }
            Optional<Point2D.Double> at = cam.project(item.position());
            if (at.isEmpty()) {
                continue;
            }
            double x = at.get().x;
            double y = at.get().y;
            if (x < -40 || y < -40 || x > getWidth() + 40 || y > getHeight() + 40) {
                continue;
            }
            if (item.isStale(now)) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
            }
            boolean labelBelow = ItemGraphics.drawPoint(g, item, x, y);
            if (store.selected().map(s -> s.uid().equals(item.uid())).orElse(false)) {
                g.setColor(new Color(0x00E5FF));
                g.setStroke(new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {4, 3}, 0));
                g.draw(new Rectangle((int) x - 17, (int) y - 17, 34, 34));
            }
            if (labelBelow) {
                tag(g, item.title(), x, y + 28);
            }
            g.setComposite(AlphaComposite.SrcOver);
            // Larger target for touch.
            hits.add(new Hit(new Rectangle((int) x - 18, (int) y - 18, 36, 36), item.uid()));
        }
        GeoPoint me = self.position();
        if (me != null && Widgets.on(Widgets.Widget.SELF_LOCATION)) {
            GnssFix fix = self.gps();
            if (fix != null && fix.accuracy() >= 5) {
                SelfMark.accuracyRing(g, cam, me, fix.accuracy());
            }
            cam.project(me).ifPresent(pt -> SelfMark.paint(g, pt.x, pt.y,
                fix != null && fix.moving() ? SelfMark.screenAngle(cam, me, fix.course(), pt) : Double.NaN,
                self.stale()));
        }
    }

    private void tag(Graphics2D g, String text, double cx, double baseline) {
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(text);
        int x = (int) (cx - w / 2.0);
        g.setColor(new Color(0, 0, 0, 170));
        g.drawString(text, x + 1, (int) baseline + 1);
        g.setColor(Color.WHITE);
        g.drawString(text, x, (int) baseline);
    }

    // Draws the navigation column.
    private void drawNav(Graphics2D g) {
        Color fg = Color.WHITE;
        Color bg = new Color(40, 40, 44, 225);
        Rectangle compass = rawCompass();
        if (!Widgets.on(Widgets.Widget.COMPASS) && !Widgets.on(Widgets.Widget.NAVIGATION)) {
            return;
        }
        if (fullscreenHandler != null) {
            drawFullscreenButton(g, bg, fg);
        }
        g.setColor(bg);
        g.fill(new Ellipse2D.Double(compass.x, compass.y, compass.width, compass.height));
        double heading = view.camera().heading();
        int cx = compass.x + compass.width / 2;
        int cy = compass.y + compass.height / 2;
        Graphics2D n = (Graphics2D) g.create();
        n.rotate(Math.toRadians(-heading), cx, cy);
        n.setColor(fg);
        n.fillPolygon(new int[] {cx, cx - 4, cx + 4}, new int[] {cy - 19, cy - 12, cy - 12}, 3);
        n.setColor(new Color(130, 130, 130));
        n.fillPolygon(new int[] {cx, cx - 4, cx + 4}, new int[] {cy + 19, cy + 12, cy + 12}, 3);
        n.fillPolygon(new int[] {cx - 19, cx - 14, cx - 14}, new int[] {cy, cy - 2, cy + 2}, 3);
        n.fillPolygon(new int[] {cx + 19, cx + 14, cx + 14}, new int[] {cy, cy - 2, cy + 2}, 3);
        n.setColor(fg);
        n.setFont(getFont().deriveFont(Font.BOLD | Font.ITALIC, Theme.size(17f)));
        FontMetrics fm = n.getFontMetrics();
        n.drawString("N", cx - fm.stringWidth("N") / 2, cy + fm.getAscent() / 2 - 2);
        n.dispose();

        Rectangle zoom = rawZoom();
        g.setColor(bg);
        g.fillRoundRect(zoom.x, zoom.y, zoom.width, zoom.height, 6, 6);
        g.setColor(fg);
        g.setStroke(new BasicStroke(3));
        int zx = zoom.x + zoom.width / 2;
        int zy1 = zoom.y + zoom.height / 4;
        int zy2 = zoom.y + 3 * zoom.height / 4;
        g.drawLine(zx - 7, zy1, zx + 7, zy1);
        g.drawLine(zx, zy1 - 7, zx, zy1 + 7);
        g.drawLine(zx - 7, zy2, zx + 7, zy2);
        g.setStroke(new BasicStroke(1));
        g.drawLine(zoom.x + 4, zoom.y + zoom.height / 2, zoom.x + zoom.width - 4, zoom.y + zoom.height / 2);

        // Tilt dial.
        Rectangle dial = rawDial();
        double tilt = 90 + view.camera().pitch();
        // Dark quarter disc with a white rim and a red needle at the angle below the horizon.
        int r = dial.width;
        int px = dial.x;
        int py = dial.y + r;
        double down = Math.max(0, Math.min(90, 90 - tilt));
        g.setColor(new Color(40, 40, 44, 230));
        g.fill(new java.awt.geom.Arc2D.Double(px - r, py - r, 2.0 * r, 2.0 * r, 0, 90, java.awt.geom.Arc2D.PIE));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(3));
        g.draw(new java.awt.geom.Arc2D.Double(px - r + 1.5, py - r + 1.5, 2.0 * r - 3, 2.0 * r - 3, 0, 90,
            java.awt.geom.Arc2D.OPEN));
        double a = Math.toRadians(down);
        g.setColor(new Color(0xE8, 0x10, 0x10));
        g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.draw(new java.awt.geom.Line2D.Double(px + 1, py - 1, px + 1 + (r - 1) * Math.cos(a),
            py - 1 - (r - 1) * Math.sin(a)));
        g.setStroke(new BasicStroke(1));
        g.setFont(getFont().deriveFont(Font.BOLD, Theme.size(15f)));
        String deg = String.format(Locale.ROOT, "%.0f°", down);
        java.awt.Shape label = g.getFont().createGlyphVector(g.getFontRenderContext(), deg).getOutline(px + 2, py - 3);
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Color.BLACK);
        g.draw(label);
        g.setColor(Color.WHITE);
        g.fill(label);
        g.setStroke(new BasicStroke(1));

        // Tilt slider.
        Rectangle s = rawSlider();
        Path2D.Double cone = new Path2D.Double();
        cone.moveTo(s.x + s.width / 2.0, s.y);
        cone.lineTo(s.x + s.width - 2, s.y + s.height);
        cone.lineTo(s.x + 2, s.y + s.height);
        cone.closePath();
        g.setColor(bg);
        g.fill(cone);
        g.setColor(new Color(200, 200, 200));
        g.setStroke(new BasicStroke(1));
        g.draw(cone);
        int knobY = s.y + (int) (s.height * (1 - tilt / 85.0));
        g.setColor(new Color(90, 90, 90));
        g.fillRoundRect(s.x - 1, knobY - 7, s.width + 2, 14, 10, 10);
        g.setColor(Color.WHITE);
        g.drawRoundRect(s.x - 1, knobY - 7, s.width + 2, 14, 10, 10);
    }

    // Fullscreen button at the top of the navigation column.
    private Rectangle rawFull() {
        return new Rectangle(18, 12, 28, 28);
    }

    private Rectangle rawCompass() {
        return new Rectangle(12, 50, 40, 40);
    }

    private Rectangle rawZoom() {
        return new Rectangle(18, 102, 28, 54);
    }

    private Rectangle rawDial() {
        return new Rectangle(16, 168, 34, 34);
    }

    private Rectangle rawSlider() {
        return new Rectangle(22, 224, 20, 110);
    }

    private static final double NAV_SCALE = 0.88;

    // Screen area of a navigation control drawn at the column's scale.
    private static Rectangle scaled(Rectangle r) {
        return new Rectangle((int) Math.round(r.x * NAV_SCALE), (int) Math.round(r.y * NAV_SCALE),
            (int) Math.round(r.width * NAV_SCALE), (int) Math.round(r.height * NAV_SCALE));
    }

    private Rectangle navFull() {
        return scaled(rawFull());
    }

    private Rectangle navCompass() {
        return scaled(rawCompass());
    }

    private Rectangle navZoom() {
        return scaled(rawZoom());
    }

    private Rectangle navDial() {
        return scaled(rawDial());
    }

    private Rectangle navSlider() {
        return scaled(rawSlider());
    }

    /** Sets the fullscreen button's action. */
    public void setFullscreenHandler(Runnable r) {
        fullscreenHandler = r;
    }

    /** Switches the button between enter and exit fullscreen. */
    public void setFullscreen(boolean on) {
        fullscreen = on;
        repaint();
    }

    // Corner brackets pointing out to enter and in to exit.
    private void drawFullscreenButton(Graphics2D g, Color bg, Color fg) {
        Rectangle r = rawFull();
        g.setColor(bg);
        g.fillRoundRect(r.x, r.y, r.width, r.height, 6, 6);
        g.setColor(fg);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        int in = 7;
        int len = 5;
        int l = r.x + in;
        int t = r.y + in;
        int rt = r.x + r.width - in;
        int b = r.y + r.height - in;
        int s = fullscreen ? -1 : 1;
        int[][] corners = {{l, t, 1, 1}, {rt, t, -1, 1}, {l, b, 1, -1}, {rt, b, -1, -1}};
        for (int[] c : corners) {
            int x = c[0] + (fullscreen ? c[2] * len : 0);
            int y = c[1] + (fullscreen ? c[3] * len : 0);
            g.drawLine(x, y, x + s * c[2] * len, y);
            g.drawLine(x, y, x, y + s * c[3] * len);
        }
        g.setStroke(new BasicStroke(1));
    }

    private void drawScale(Graphics2D g, Camera cam) {
        double mpp = cam.groundResolution();
        if (!(mpp > 0)) {
            return;
        }
        // Bar sized to the longest round distance that fits, so it grows and shrinks with the zoom.
        double meters = scaleMeters(mpp * MAX_SCALE_PX);
        int px = (int) Math.round(meters / mpp);
        int x = 8;
        int y = getHeight() - 52;
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.5f));
        g.drawLine(x, y, x + px, y);
        g.drawLine(x, y - 9, x, y);
        g.drawLine(x + px, y, x + px, y + 9);
        g.setStroke(new BasicStroke(1));
        g.setFont(getFont().deriveFont(Font.BOLD | Font.ITALIC, Theme.size(12f)));
        String text = scaleText(meters);
        FontMetrics fm = g.getFontMetrics();
        int tw = fm.stringWidth(text);
        int pillH = fm.getAscent() + fm.getDescent() + 2;
        int pillW = tw + 16;
        int pillX = x + px / 2 - pillW / 2;
        int pillY = y - pillH / 2;
        g.setColor(new Color(0, 0, 0, 225));
        g.fillRoundRect(pillX, pillY, pillW, pillH, pillH, pillH);
        g.setColor(new Color(150, 150, 150));
        g.drawRoundRect(pillX, pillY, pillW, pillH, pillH, pillH);
        g.setColor(Color.WHITE);
        g.drawString(text, pillX + 8, pillY + 1 + fm.getAscent());
    }

    private static final int MAX_SCALE_PX = 240;

    /** Longest distance of 1, 2, 2.5 or 5 times a power of ten that is no more than the given meters. */
    static double scaleMeters(double most) {
        double pow = Math.pow(10, Math.floor(Math.log10(most)));
        for (double step : new double[] {5, 2.5, 2, 1}) {
            if (step * pow <= most) {
                return step * pow;
            }
        }
        return pow;
    }

    /** Scale bar label in meters below 10 km and in kilometers above. */
    static String scaleText(double meters) {
        if (meters < 10_000) {
            return String.format(Locale.ROOT, "%d m", Math.round(meters));
        }
        double km = meters / 1000;
        return km < 100 ? String.format(Locale.ROOT, "%.1f km", km) : String.format(Locale.ROOT, "%,d km", Math.round(km));
    }

    // Eye altitude, heading, pointer position and elevation on a dark rounded strip.
    private void drawReadout(Graphics2D g) {
        if (view == null) {
            return;
        }
        CameraState s = view.camera();
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "Eye Alt %,d m Heading %.1f°",
            Math.round(s.height()), headingSigned(s.heading())));
        if (pointer.isPresent()) {
            sb.append(' ').append(format.format(pointer.get())).append(" Elev ")
                .append(elevationText(pointer.get(), s.height()));
        } else {
            sb.append(" Off Globe");
        }
        g.setFont(getFont().deriveFont(Font.PLAIN, Theme.size(13f)));
        FontMetrics fm = g.getFontMetrics();
        String text = sb.toString();
        int h = fm.getAscent() + fm.getDescent() + 4;
        int x = 4;
        int y = getHeight() - h - 4;
        g.setColor(new Color(0, 0, 0, 128));
        g.fillRoundRect(x, y, fm.stringWidth(text) + 12, h, h, h);
        g.setColor(Color.WHITE);
        g.drawString(text, x + 6, y + 2 + fm.getAscent());
    }

    /** Heading folded into -180 to 180 degrees. */
    static double headingSigned(double heading) {
        double h = ((heading % 360) + 360) % 360;
        return h > 180 ? h - 360 : h;
    }

    // Whole-number reading, or dashes when unknown.
    private static String reading(double v) {
        return Double.isNaN(v) ? "---" : String.format(Locale.ROOT, "%,.0f", v);
    }

    // Own position box, or the NO GPS prompt.
    private void drawPositionOverlay(Graphics2D g) {
        Palette p = Theme.palette();
        List<String> lines = new ArrayList<>();
        List<Color> colors = new ArrayList<>();
        GeoPoint me = self.position();
        if (self.fix() != Self.Fix.GPS) {
            lines.add("NO GPS");
            colors.add(p.alert());
        } else if (self.stale()) {
            lines.add("GPS LOST");
            colors.add(p.alert());
        }
        if (me == null) {
            lines.add("Please click here to set");
            lines.add("your location manually");
            colors.add(p.alert());
            colors.add(p.alert());
        } else {
            lines.add("Callsign: " + self.callsign());
            lines.add(format.format(me));
            GnssFix fix = self.gps();
            boolean alt = fix != null && !Double.isNaN(fix.altitudeMsl());
            boolean course = fix != null && fix.moving() && !Double.isNaN(fix.course());
            boolean speed = fix != null && !Double.isNaN(fix.speed());
            lines.add((alt ? sa.core.geo.Units.height(fix.altitudeMsl()) : "---") + " MSL      "
                + (course ? sa.core.geo.Units.bearing(fix.course(), me, false) : "---"));
            lines.add((speed ? sa.core.geo.Units.speed(fix.speed()) : "---") + "        +/- "
                + reading(fix == null ? Double.NaN : fix.accuracy()) + "m");
            for (int i = 0; i < 4; i++) {
                colors.add(p.cyan());
            }
        }
        g.setFont(getFont().deriveFont(Font.PLAIN, Theme.size(13.5f)));
        FontMetrics fm = g.getFontMetrics();
        int w = 0;
        for (String l : lines) {
            w = Math.max(w, fm.stringWidth(l));
        }
        int lineH = fm.getHeight();
        int h = lineH * lines.size() + 6;
        int x = getWidth() - w - 14;
        int y = getHeight() - h - 8;
        // Translucent rounded box behind the text.
        g.setColor(new Color(0, 0, 0, 140));
        g.fillRoundRect(x - 8, y, w + 16, h, 12, 12);
        int ty = y + 3 + fm.getAscent();
        for (int i = 0; i < lines.size(); i++) {
            g.setColor(colors.get(i));
            g.drawString(lines.get(i), x, ty);
            ty += lineH;
        }
    }

    // Elevation text, or an ellipsis while the tile loads.
    private String elevationText(GeoPoint at, double eyeHeight) {
        if (elevation == null) {
            return "N/A";
        }
        return switch (elevation.at(at, sa.app.maps.Elevation.zoomFor(eyeHeight))) {
            case sa.app.maps.Elevation.Reading.Meters m -> sa.core.geo.Units.height(m.value()) + " msl";
            case sa.app.maps.Elevation.Reading.Loading l -> "...";
            case sa.app.maps.Elevation.Reading.Unavailable u -> "N/A";
        };
    }

    /** Sets the elevation source for the readout. */
    public void setElevation(sa.app.maps.Elevation e) {
        elevation = e;
        e.addListener(() -> SwingUtilities.invokeLater(this::repaint));
    }

    private Rectangle positionOverlayBounds() {
        return new Rectangle(getWidth() - 260, getHeight() - 140, 260, 140);
    }

    private void drawBanner(Graphics2D g, String text) {
        g.setFont(getFont().deriveFont(Font.BOLD, Theme.size(14f)));
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(text) + 30;
        int x = (getWidth() - w) / 2;
        g.setColor(new Color(0x2E7D32));
        g.fillRect(x, 10, w, 30);
        g.setColor(Color.WHITE);
        g.drawString(text, x + 15, 10 + 20);
    }

    private static void centerd(Graphics2D g, String s, int cx, int baseline) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s, cx - fm.stringWidth(s) / 2, baseline);
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    private Optional<GeoPoint> geoAt(int x, int y) {
        if (view == null) {
            return Optional.empty();
        }
        Frame f = frame;
        Camera cam = f != null ? f.camera() : view.currentCamera();
        return CameraMath.pickGround(cam, x, y, surface).map(p -> p.withHeight(0));
    }

    private Optional<String> itemAt(Point p) {
        for (int i = hits.size() - 1; i >= 0; i--) {
            if (hits.get(i).box().contains(p)) {
                return Optional.of(hits.get(i).uid());
            }
        }
        return shapeAt(p);
    }

    // The topmost shape under a point.
    private Optional<String> shapeAt(Point p) {
        List<String> all = shapesAt(p);
        return all.isEmpty() ? Optional.empty() : Optional.of(all.get(0));
    }

    // Shapes whose lines pass within a few pixels of a point or whose fill covers it, topmost first.
    private List<String> shapesAt(Point p) {
        Frame f = frame;
        List<String> out = new ArrayList<>();
        if (f == null) {
            return out;
        }
        Surface cam = new Surface(f.camera(), surface);
        BasicStroke near = new BasicStroke(2 * LINE_REACH, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        List<MapItem> items = new ArrayList<>(store.all());
        for (int i = items.size() - 1; i >= 0; i--) {
            MapItem item = items.get(i);
            if (item.shape().isEmpty() || store.isHidden(item.uid())) {
                continue;
            }
            boolean filled = item.shape().get().closed() && item.shape().get().fillArgb() != null;
            for (Path2D.Double line : ItemGraphics.screenLines(cam, item, item.shape().get())) {
                if (near.createStrokedShape(line).contains(p) || filled && line.contains(p)) {
                    out.add(item.uid());
                    break;
                }
            }
        }
        return out;
    }

    // Every point symbol and shape under a screen point, topmost first.
    private List<String> itemsAt(Point p) {
        List<String> out = new ArrayList<>();
        for (int i = hits.size() - 1; i >= 0; i--) {
            if (hits.get(i).box().contains(p) && !out.contains(hits.get(i).uid())) {
                out.add(hits.get(i).uid());
            }
        }
        for (String uid : shapesAt(p)) {
            if (!out.contains(uid)) {
                out.add(uid);
            }
        }
        return out;
    }

    // Asks which item was meant when several are under the click, then opens its menu.
    private void chooseThenOpen(List<MapItem> items, Point p) {
        javax.swing.JPopupMenu menu = new javax.swing.JPopupMenu();
        javax.swing.JMenuItem head = new javax.swing.JMenuItem("Select an Object");
        head.setEnabled(false);
        menu.add(head);
        menu.addSeparator();
        for (MapItem it : items) {
            javax.swing.JMenuItem m = new javax.swing.JMenuItem(it.title());
            m.addActionListener(e -> openRadial(it, p));
            menu.add(m);
        }
        menu.show(this, p.x, p.y);
    }

    // Right click starts Quick Move on a point, opens the menu on a shape, or the drop menu on empty map.
    private void rightClick(Point p) {
        if (radial != null) {
            radial = null;
            repaint();
            return;
        }
        if (drawKind != null || pick != null) {
            return;
        }
        Optional<MapItem> item = itemAt(p).flatMap(store::get);
        if (item.isPresent() && item.get().shape().isEmpty()) {
            MapItem it = item.get();
            store.select(it.uid());
            armPick("Click anywhere on the map to move " + it.title() + ". Esc to cancel.", np -> {
                radialPoint = np;
                radialHandler.act("move", it, this);
            });
        } else if (item.isPresent()) {
            openRadial(item.get(), p);
        } else {
            geoAt(p.x, p.y).ifPresent(g -> {
                radialPoint = g;
                Point2D.Double at = centerFor(p.x, p.y);
                radial = new RadialMenu(RadialMenu.MAP_ACTIONS, at.x, at.y, 36);
                radialItem = null;
                repaint();
            });
        }
    }

    /** Color breadcrumb trails are drawn in. */
    public static volatile Color trackColor = new Color(0xFF, 0xD5, 0x4F);
    /** Width in pixels breadcrumb trails are drawn with. */
    public static volatile float trackWidth = 2.5f;
    /** Color of our own device track. */
    public static volatile Color deviceTrackColor = new Color(0x00, 0xE5, 0xFF);
    /** Line width of our own device track. */
    public static volatile float deviceTrackWidth = 3f;

    /** Sets whether radial menus recenter the globe on the clicked spot first. */
    public static void setCenterOnClick(boolean on) {
        centerOnClick = on;
    }

    // Moves the ground under a screen point to the middle of the globe and returns where the menu goes.
    private Point2D.Double centerFor(double x, double y) {
        if (!centerOnClick || controller == null || controller.isLocked()) {
            return new Point2D.Double(x, y);
        }
        double cx = getWidth() / 2.0;
        double cy = getHeight() / 2.0;
        controller.pan(x, y, cx, cy);
        return new Point2D.Double(cx, cy);
    }

    /** Point where the last map menu opened or Quick Move was sent. */
    public GeoPoint radialPoint() {
        return radialPoint;
    }

    // Opens the item menu on a point's symbol, or where a shape's line was clicked.
    private void openRadial(MapItem item, Point clicked) {
        Frame f = frame;
        if (f == null) {
            return;
        }
        Optional<Point2D.Double> at = item.shape().isPresent() && clicked != null
            ? Optional.of(new Point2D.Double(clicked.x, clicked.y))
            : new Surface(f.camera(), surface).project(item.position());
        at.ifPresent(s0 -> {
            Point2D.Double s = centerFor(s0.x, s0.y);
            boolean mine = item.origin() == MapItem.Origin.MINE;
            radial = new RadialMenu(RadialMenu.forItem(item.shape().isPresent(),
                item.shape().map(sa.core.cot.TakGraphics.Shape::closed).orElse(false),
                item.kind() == MapItem.Kind.CONTACT, mine && !store.history(item.uid()).isEmpty(),
                radialHandler != null && radialHandler.hasAlarms(item)), s.x, s.y);
            radialItem = item;
            store.select(item.uid());
            repaint();
        });
    }

    // Drawing input.

    // Shapes that a press and drag draws, as TAKX does.
    private static boolean rubberKind(Drawings.Kind k) {
        return k == Drawings.Kind.ARROW || k == Drawings.Kind.RECTANGLE || k == Drawings.Kind.SQUARE
            || k == Drawings.Kind.CIRCLE || k == Drawings.Kind.ELLIPSE || k == Drawings.Kind.RANGE_RING
            || k == Drawings.Kind.BULLSEYE;
    }

    // Defining points for a shape dragged from one point to another, with an ellipse's radii east and north.
    static List<GeoPoint> rubberPoints(Drawings.Kind kind, GeoPoint from, GeoPoint to) {
        if (kind != Drawings.Kind.ELLIPSE) {
            return List.of(from, to);
        }
        GeoPoint east = GeoPoint.of(from.latitude(), to.longitude());
        GeoPoint north = GeoPoint.of(to.latitude(), from.longitude());
        double e = sa.core.geo.Geodesy.inverse(from, east).distanceMeters();
        double n = sa.core.geo.Geodesy.inverse(from, north).distanceMeters();
        if (e < 1 || n < 1) {
            return List.of(from, to);
        }
        return e >= n ? List.of(from, east, north) : List.of(from, north, east);
    }

    private void addDrawPoint(GeoPoint p) {
        drawPoints.add(p);
        int needed = switch (drawKind) {
            case ARROW, RECTANGLE, SQUARE, CIRCLE, RANGE_RING, BULLSEYE, MEASURE -> 2;
            case ELLIPSE -> 3;
            case LABEL -> 1;
            default -> Integer.MAX_VALUE;
        };
        if (drawPoints.size() >= needed) {
            finishDrawing();
        }
        repaint();
    }

    private void finishDrawing() {
        if (drawKind == null) {
            return;
        }
        int min = drawKind == Drawings.Kind.POLYGON ? 3 : drawKind == Drawings.Kind.LABEL ? 1 : 2;
        if (drawPoints.size() < min) {
            return;
        }
        List<GeoPoint> pts = List.copyOf(drawPoints);
        Consumer<List<GeoPoint>> done = drawDone;
        drawStop = null;
        cancelInteraction();
        done.accept(pts);
    }

    // Keyboard navigation.

    private void bindKeys() {
        // Delete and Backspace delete the selected item when no tool is running.
        for (String stroke : new String[] {"DELETE", "BACK_SPACE"}) {
            key(stroke, () -> {
                if (pick == null && pickItem == null && drawKind == null && radialHandler != null) {
                    radial = null;
                    store.selected().ifPresent(item -> radialHandler.act("delete", item, this));
                }
            });
        }
        // Esc cancels the active tool, or leaves fullscreen.
        key("ESCAPE", () -> {
            if (pick == null && pickItem == null && drawKind == null && radial == null && fullscreen
                && fullscreenHandler != null) {
                fullscreenHandler.run();
            } else {
                cancelInteraction();
            }
        });
        key("ENTER", () -> {
            if (radial != null) {
                chooseHighlighted();
            } else {
                finishDrawing();
            }
        });
        key("SPACE", () -> {
            if (radial != null) {
                chooseHighlighted();
            } else {
                aim();
                mouse.tap(middle(), 1);
            }
        });
        for (String stroke : new String[] {"shift F10", "CONTEXT_MENU"}) {
            key(stroke, () -> {
                aim();
                rightClick(middle());
            });
        }
        key("HOME", () -> {
            if (controller != null) {
                controller.resetHeadingAndTilt();
            }
        });
        key("PAGE_UP", () -> zoomCenter(0.7));
        key("PAGE_DOWN", () -> zoomCenter(1.4));
        key("ctrl LEFT", () -> arrow(-0.01, 0));
        key("ctrl RIGHT", () -> arrow(0.01, 0));
        key("ctrl UP", () -> arrow(0, -0.01));
        key("ctrl DOWN", () -> arrow(0, 0.01));
        key("BACK_SPACE", () -> {
            if (!drawPoints.isEmpty()) {
                drawPoints.remove(drawPoints.size() - 1);
                repaint();
            }
        });
        key("LEFT", () -> arrow(-0.1, 0));
        key("RIGHT", () -> arrow(0.1, 0));
        key("UP", () -> arrow(0, -0.1));
        key("DOWN", () -> arrow(0, 0.1));
        key("shift LEFT", () -> orbit(-5, 0));
        key("shift RIGHT", () -> orbit(5, 0));
        key("shift UP", () -> orbit(0, -5));
        key("shift DOWN", () -> orbit(0, 5));
        key("PLUS", () -> zoomCenter(0.7));
        key("EQUALS", () -> zoomCenter(0.7));
        key("ADD", () -> zoomCenter(0.7));
        key("MINUS", () -> zoomCenter(1.4));
        key("SUBTRACT", () -> zoomCenter(1.4));
    }

    private void key(String stroke, Runnable r) {
        String name = "sa-" + stroke;
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(stroke), name);
        getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    // Arrow keys step through an open menu, and move the map otherwise.
    private void arrow(double fx, double fy) {
        if (radial != null) {
            radial.step(fx + fy > 0 ? 1 : -1);
            repaint();
            return;
        }
        panBy(fx, fy);
        aim();
    }

    private void aim() {
        keyAim = true;
        Point p = middle();
        pointer = geoAt(p.x, p.y);
        pointerListeners.forEach(l -> l.pointer(pointer));
        repaint();
    }

    private Point middle() {
        return new Point(getWidth() / 2, getHeight() / 2);
    }

    private void chooseHighlighted() {
        RadialMenu.Action a = radial.highlighted();
        if (a != null && a.enabled()) {
            MapItem item = radialItem;
            radial = null;
            radialHandler.act(a.id(), item, this);
            repaint();
        }
    }

    private void drawAim(Graphics2D g) {
        Point p = middle();
        for (int pass = 0; pass < 2; pass++) {
            g.setColor(pass == 0 ? Color.BLACK : Color.WHITE);
            g.setStroke(new java.awt.BasicStroke(pass == 0 ? 4f : 2f));
            g.drawLine(p.x - 16, p.y, p.x - 5, p.y);
            g.drawLine(p.x + 5, p.y, p.x + 16, p.y);
            g.drawLine(p.x, p.y - 16, p.x, p.y - 5);
            g.drawLine(p.x, p.y + 5, p.x, p.y + 16);
        }
    }

    @Override
    public void pinchStarted() {
        mouse.stopHold();
        moved = true;
        orbiting = false;
        rubberFrom = null;
        if (rubber) {
            rubber = false;
            drawPoints.clear();
        }
        repaint();
    }

    @Override
    public void pinched(sa.app.ui.TwoFingers.Step s) {
        if (controller == null) {
            return;
        }
        if (s.tilt() != 0) {
            controller.orbit(0, s.tilt() * 0.25);
            return;
        }
        controller.pan(s.from().x, s.from().y, s.to().x, s.to().y);
        if (s.scale() != 1) {
            controller.zoom(1 / s.scale(), s.to().x, s.to().y);
        }
        if (s.turn() != 0) {
            controller.orbit(-s.turn(), 0);
        }
    }

    private void panBy(double fx, double fy) {
        if (controller != null) {
            double cx = getWidth() / 2.0;
            double cy = getHeight() / 2.0;
            controller.pan(cx + fx * getWidth(), cy + fy * getHeight(), cx, cy);
        }
    }

    private void orbit(double dh, double dp) {
        if (controller != null) {
            controller.orbit(dh, dp);
        }
    }

    private void zoomCenter(double factor) {
        if (controller != null) {
            controller.zoom(factor, getWidth() / 2.0, getHeight() / 2.0);
        }
    }

    // Moves the held corner, or every corner by the same change in latitude and longitude, to follow the pointer.
    private void dragHandles(MouseEvent e) {
        Optional<GeoPoint> to = geoAt(e.getX(), e.getY());
        if (to.isEmpty()) {
            return;
        }
        if (heldHandle == MOVE_ALL) {
            double dLat = to.get().latitude() - heldFrom.latitude();
            double dLon = to.get().longitude() - heldFrom.longitude();
            List<GeoPoint> shifted = new ArrayList<>();
            for (GeoPoint p : handles) {
                shifted.add(GeoPoint.of(Math.max(-85, Math.min(85, p.latitude() + dLat)),
                    GeoPoint.normalizeLongitude(p.longitude() + dLon)));
            }
            handles = shifted;
            heldFrom = to.get();
        } else {
            handles.set(heldHandle, to.get());
        }
        if (handleEditor != null) {
            handleEditor.moved(List.copyOf(handles));
        }
        repaint();
    }

    private final class Mouse extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent e) {
            requestFocusInWindow();
            keyAim = false;
            pressAt = e.getPoint();
            lastDrag = e.getPoint();
            moved = false;
            tiltDrag = view != null && navSlider().contains(e.getPoint());
            orbiting = SwingUtilities.isRightMouseButton(e) || SwingUtilities.isMiddleMouseButton(e);
            if (drawKind != null && freehand && SwingUtilities.isLeftMouseButton(e)) {
                geoAt(e.getX(), e.getY()).ifPresent(drawPoints::add);
            }
            if (drawKind != null && !freehand && rubberKind(drawKind) && drawPoints.isEmpty()
                && SwingUtilities.isLeftMouseButton(e)) {
                rubberFrom = geoAt(e.getX(), e.getY()).orElse(null);
            }
            if (handles != null && SwingUtilities.isLeftMouseButton(e)) {
                heldHandle = handleAt(e.getPoint());
                heldFrom = heldHandle == MOVE_ALL ? geoAt(e.getX(), e.getY()).orElse(null) : null;
                if (heldHandle == MOVE_ALL && heldFrom == null) {
                    heldHandle = NO_HANDLE;
                }
                if (heldHandle != NO_HANDLE) {
                    stopHold();
                    repaint();
                    return;
                }
            }
            // Press and hold acts as a right button.
            stopHold();
            if (SwingUtilities.isLeftMouseButton(e) && drawKind == null) {
                holdTimer = new Timer(HOLD_MS, ev -> {
                    if (!moved) {
                        orbiting = true;
                        itemAt(pressAt).flatMap(store::get).ifPresent(it -> openRadial(it, pressAt));
                    }
                });
                holdTimer.setRepeats(false);
                holdTimer.start();
            }
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            stopHold();
            if (heldHandle != NO_HANDLE) {
                heldHandle = NO_HANDLE;
                heldFrom = null;
                if (handleEditor != null && moved) {
                    handleEditor.released(List.copyOf(handles));
                }
                repaint();
            }
            if (drawKind != null && freehand && drawPoints.size() > 1) {
                finishDrawing();
            }
            if (rubber) {
                Optional<GeoPoint> end = geoAt(e.getX(), e.getY());
                if (end.isPresent()) {
                    List<GeoPoint> pts = rubberPoints(drawKind, rubberFrom, end.get());
                    drawPoints.clear();
                    drawPoints.addAll(pts);
                    finishDrawing();
                }
                rubber = false;
            }
            rubberFrom = null;
            pressAt = null;
            lastDrag = null;
            tiltDrag = false;
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (lastDrag == null || controller == null) {
                return;
            }
            if (sa.app.ui.Touch.several()) {
                lastDrag = e.getPoint();
                return;
            }
            if (pressAt != null && pressAt.distance(e.getPoint()) > TOUCH_SLOP) {
                moved = true;
                if (holdTimer != null && holdTimer.isRunning()) {
                    stopHold();
                }
            }
            if (!moved) {
                return;
            }
            if (heldHandle != NO_HANDLE && handles != null) {
                dragHandles(e);
                lastDrag = e.getPoint();
                pointerMoved(e);
                return;
            }
            if (tiltDrag) {
                Rectangle s = navSlider();
                double frac = Math.max(0, Math.min(1, (e.getY() - s.y) / (double) s.height));
                controller.tiltTo(-90 + CameraMath.MAX_TILT * (1 - frac));
            } else if (drawKind != null && freehand) {
                geoAt(e.getX(), e.getY()).ifPresent(drawPoints::add);
                repaint();
            } else if (rubberFrom != null && !orbiting) {
                if (drawPoints.isEmpty()) {
                    drawPoints.add(rubberFrom);
                }
                rubber = true;
                repaint();
            } else if (orbiting) {
                controller.orbit((e.getX() - lastDrag.x) * 0.25, -(e.getY() - lastDrag.y) * 0.25);
            } else {
                controller.pan(lastDrag.x, lastDrag.y, e.getX(), e.getY());
            }
            lastDrag = e.getPoint();
            pointerMoved(e);
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            keyAim = false;
            if (radial != null) {
                radial.hover(e.getX(), e.getY());
                repaint();
            }
            pointerMoved(e);
            if (drawKind != null) {
                repaint();
            }
        }

        @Override
        public void mouseExited(MouseEvent e) {
            pointer = Optional.empty();
            pointerListeners.forEach(l -> l.pointer(Optional.empty()));
            repaint();
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            if (controller == null) {
                return;
            }
            // Ctrl zooms faster.
            double base = (e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0 ? 1.6 : 1.15;
            controller.zoom(Math.pow(base, e.getPreciseWheelRotation()), e.getX(), e.getY());
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (SwingUtilities.isRightMouseButton(e) && !moved) {
                rightClick(e.getPoint());
                return;
            }
            if (!SwingUtilities.isLeftMouseButton(e) || moved) {
                return;
            }
            tap(e.getPoint(), e.getClickCount());
        }

        private void tap(Point p, int clicks) {
            if (radial != null) {
                RadialMenu.Action a = radial.at(p.x, p.y);
                MapItem item = radialItem;
                if (a != null && a.enabled()) {
                    radial = null;
                    radialHandler.act(a.id(), item, GlobePane.this);
                } else if (!radial.contains(p.x, p.y)) {
                    radial = null;
                }
                repaint();
                return;
            }
            if (controller != null && navClick(p)) {
                return;
            }
            if (drawKind != null) {
                if (!freehand) {
                    if (clicks == 2) {
                        finishDrawing();
                    } else {
                        geoAt(p.x, p.y).ifPresent(GlobePane.this::addDrawPoint);
                    }
                }
                return;
            }
            if (pickItem != null) {
                Optional<MapItem> item = itemAt(p).flatMap(store::get);
                if (item.isPresent()) {
                    Consumer<MapItem> done = pickItem;
                    cancelInteraction();
                    done.accept(item.get());
                }
                return;
            }
            if (pick != null) {
                Optional<GeoPoint> g = geoAt(p.x, p.y);
                if (g.isPresent()) {
                    Consumer<GeoPoint> done = pick;
                    drawStop = null;
                    cancelInteraction();
                    done.accept(g.get());
                }
                return;
            }
            if (self.position() == null && positionOverlayBounds().contains(p)) {
                armPick("Click on the globe to set your location", self::setManualPosition);
                return;
            }
            List<MapItem> under = itemsAt(p).stream().map(store::get).flatMap(Optional::stream).toList();
            if (under.size() > 1) {
                chooseThenOpen(under, p);
                return;
            }
            if (under.size() == 1) {
                openRadial(under.get(0), p);
                return;
            }
            if (clicks == 2 && controller != null) {
                controller.zoom(0.5, p.x, p.y);
            } else {
                store.select(null);
            }
        }

        private boolean navClick(Point p) {
            if (fullscreenHandler != null && navFull().contains(p)) {
                fullscreenHandler.run();
                return true;
            }
            if (navCompass().contains(p)) {
                controller.resetHeading();
                return true;
            }
            Rectangle z = navZoom();
            if (z.contains(p)) {
                controller.zoom(p.y < z.y + z.height / 2 ? 0.5 : 2.0, getWidth() / 2.0, getHeight() / 2.0);
                return true;
            }
            if (navDial().contains(p)) {
                controller.resetTilt();
                return true;
            }
            return navSlider().contains(p);
        }

        private void pointerMoved(MouseEvent e) {
            pointer = geoAt(e.getX(), e.getY());
            pointerListeners.forEach(l -> l.pointer(pointer));
            repaint(0, getHeight() - 30, getWidth(), 30);
        }

        private void stopHold() {
            if (holdTimer != null) {
                holdTimer.stop();
                holdTimer = null;
            }
        }
    }
}
