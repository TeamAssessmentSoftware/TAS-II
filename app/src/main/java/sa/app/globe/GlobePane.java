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
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import sa.app.model.MapItem;
import sa.app.model.MapItemStore;
import sa.app.model.Self;
import sa.app.ui.Palette;
import sa.app.ui.Theme;
import sa.core.coord.CoordFormat;
import sa.core.geo.Geodesy;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.Frame;
import sa.engine.GlobeView;

/**
 * One globe on screen: the engine's frame with map items, the navigation control, the scale bar
 * and the location box drawn over it. Mouse: left drag pans, wheel zooms, right drag orbits.
 */
public final class GlobePane extends JComponent {

    public interface PointerListener {
        void pointer(Optional<GeoPoint> where);
    }

    private static final int NAV = 74;

    private final GlobeView view;
    private final String failure;
    private final CameraController controller;
    private final MapItemStore store;
    private final Self self;
    private final List<PointerListener> pointerListeners = new ArrayList<>();
    private volatile Frame frame;
    private CoordFormat format = CoordFormat.MGRS;
    private Consumer<GeoPoint> pick;
    private String banner;
    private Point dragFrom;
    private boolean orbiting;
    private boolean active;
    private final List<Hit> hits = new ArrayList<>();

    private record Hit(Rectangle box, String uid) {
    }

    public GlobePane(GlobeView view, String failure, MapItemStore store, Self self) {
        this.view = view;
        this.failure = failure;
        this.store = store;
        this.self = self;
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
                    view.resize(Math.max(1, getWidth()), Math.max(1, getHeight()));
                }
            });
        }
        store.addListener((item, removed) -> repaint());
        self.addListener(() -> SwingUtilities.invokeLater(this::repaint));
        Mouse m = new Mouse();
        addMouseListener(m);
        addMouseMotionListener(m);
        addMouseWheelListener(m);
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
        getActionMap().put("cancel", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                cancelPick();
            }
        });
    }

    public CameraController controller() {
        return controller;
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

    public void setActive(boolean on) {
        active = on;
        repaint();
    }

    /** Arms a one-shot map click, with a banner telling the user what to do. Esc cancels. */
    public void armPick(String prompt, Consumer<GeoPoint> onPick) {
        pick = onPick;
        banner = prompt;
        requestFocusInWindow();
        repaint();
    }

    public void cancelPick() {
        pick = null;
        banner = null;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        Palette p = Theme.palette();
        g.setColor(new Color(0x0B0D11));
        g.fillRect(0, 0, getWidth(), getHeight());
        Frame f = frame;
        if (f != null) {
            view.beginPaint(f);
            try {
                g.drawImage(f.image(), 0, 0, null);
            } finally {
                view.endPaint();
            }
            drawItems(g, f.camera());
            drawScale(g, f.camera());
        } else {
            g.setColor(p.textDim());
            g.setFont(getFont().deriveFont(14f));
            String msg = failure != null ? "Globe unavailable: " + failure : "Starting the globe...";
            centred(g, msg, getWidth() / 2, getHeight() / 2);
        }
        if (view != null) {
            drawNav(g);
        }
        drawLocationBox(g);
        if (banner != null) {
            drawBanner(g, banner);
        }
        if (active) {
            g.setColor(p.accent());
            g.setStroke(new BasicStroke(2));
            g.drawRect(1, 1, getWidth() - 3, getHeight() - 3);
        }
        g.dispose();
    }

    private void drawItems(Graphics2D g, Camera cam) {
        hits.clear();
        Instant now = Instant.now();
        g.setFont(getFont().deriveFont(Font.BOLD, 11f));
        for (MapItem item : store.all()) {
            Optional<Point2D.Double> at = cam.project(item.position().withHeight(0));
            if (at.isEmpty()) {
                continue;
            }
            double x = at.get().x;
            double y = at.get().y;
            if (x < -40 || y < -40 || x > getWidth() + 40 || y > getHeight() + 40) {
                continue;
            }
            boolean stale = item.isStale(now);
            if (stale) {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
            }
            Symbols.frame(g, item.affiliation(), x, y, 18);
            boolean selected = store.selected().map(s -> s.uid().equals(item.uid())).orElse(false);
            if (selected) {
                g.setColor(Theme.palette().accentBold());
                g.setStroke(new BasicStroke(2));
                g.draw(new Ellipse2D.Double(x - 18, y - 18, 36, 36));
            }
            label(g, item.title(), x, y + 24);
            g.setComposite(AlphaComposite.SrcOver);
            hits.add(new Hit(new Rectangle((int) x - 14, (int) y - 14, 28, 28), item.uid()));
        }
        GeoPoint me = self.position();
        if (me != null) {
            cam.project(me.withHeight(0)).ifPresent(pt -> {
                g.setColor(Color.BLACK);
                g.fill(new Ellipse2D.Double(pt.x - 8, pt.y - 8, 16, 16));
                g.setColor(Theme.palette().cyan());
                g.fill(new Ellipse2D.Double(pt.x - 6, pt.y - 6, 12, 12));
                label(g, self.callsign(), pt.x, pt.y + 22);
            });
        }
    }

    private void label(Graphics2D g, String text, double cx, double y) {
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(text);
        int x = (int) (cx - w / 2.0);
        g.setColor(new Color(0, 0, 0, 170));
        g.fillRect(x - 3, (int) y - fm.getAscent(), w + 6, fm.getHeight());
        g.setColor(Color.WHITE);
        g.drawString(text, x, (int) y);
    }

    // the TAKX navigation control: pan ring, zoom, rotate and tilt, top right
    private void drawNav(Graphics2D g) {
        int x = getWidth() - NAV - 12;
        int y = 12;
        Color fg = new Color(255, 255, 255, 190);
        Color bg = new Color(0, 0, 0, 90);
        int r = 22;
        int cx = x + NAV / 2;
        int cy = y + r + 2;
        g.setColor(bg);
        g.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        g.setColor(fg);
        g.setStroke(new BasicStroke(1.5f));
        g.draw(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        // north arrow turns with heading
        double h = view.camera().heading();
        Graphics2D n = (Graphics2D) g.create();
        n.rotate(Math.toRadians(-h), cx, cy);
        n.setColor(Theme.palette().alert());
        n.fillPolygon(new int[] {cx, cx - 5, cx + 5}, new int[] {cy - r + 3, cy - 4, cy - 4}, 3);
        n.setColor(fg);
        n.fillPolygon(new int[] {cx, cx - 5, cx + 5}, new int[] {cy + r - 3, cy + 4, cy + 4}, 3);
        n.dispose();
        // icons, not glyphs: not every system font has the arrow characters
        String[] icons = {"add", "remove", "refresh", "3d_rotation"};
        for (int i = 0; i < 4; i++) {
            Rectangle b = navButton(i);
            g.setColor(bg);
            g.fill(b);
            g.setColor(fg);
            g.draw(b);
            sa.app.ui.Icons.get(icons[i], 16, fg).paintIcon(this, g, b.x + (b.width - 16) / 2, b.y + (b.height - 16) / 2);
        }
    }

    private Rectangle navButton(int i) {
        int x = getWidth() - NAV - 12;
        int y = 12 + 2 * 22 + 2 + 8;
        int size = 22;
        int col = i % 2;
        int row = i / 2;
        return new Rectangle(x + 8 + col * (size + 14), y + row * (size + 6), size, size);
    }

    private Rectangle navRing() {
        int cx = getWidth() - NAV - 12 + NAV / 2;
        return new Rectangle(cx - 22, 12 + 2, 44, 44);
    }

    private void drawScale(Graphics2D g, Camera cam) {
        double mpp = cam.groundResolution();
        if (!(mpp > 0)) {
            return;
        }
        double target = mpp * 120;
        double pow = Math.pow(10, Math.floor(Math.log10(target)));
        double nice = pow * (target / pow >= 5 ? 5 : target / pow >= 2 ? 2 : 1);
        int px = (int) (nice / mpp);
        int x = 14;
        int y = getHeight() - 18;
        g.setColor(new Color(0, 0, 0, 120));
        g.fillRect(x - 4, y - 18, px + 8, 24);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2));
        g.drawLine(x, y, x + px, y);
        g.drawLine(x, y - 5, x, y);
        g.drawLine(x + px, y - 5, x + px, y);
        g.setFont(getFont().deriveFont(11f));
        String text = nice >= 1000 ? fmt(nice / 1000) + " km" : fmt(nice) + " m";
        g.drawString(text, x + 3, y - 6);
    }

    // bottom right, as in TAKX: who and where we are, or NO GPS
    private void drawLocationBox(Graphics2D g) {
        Palette p = Theme.palette();
        List<String> lines = new ArrayList<>();
        boolean noFix = self.fix() != Self.Fix.GPS;
        GeoPoint me = self.position();
        lines.add("Callsign: " + self.callsign());
        if (me != null) {
            lines.add(format.format(me));
            if (me.hasHeight()) {
                lines.add(String.format(Locale.ROOT, "%.0f ft HAE", me.heightHae() * 3.28084));
            }
        } else {
            lines.add("Click here to set your location");
        }
        g.setFont(getFont().deriveFont(Font.BOLD, 12f));
        FontMetrics fm = g.getFontMetrics();
        int w = 0;
        for (String l : lines) {
            w = Math.max(w, fm.stringWidth(l));
        }
        int lineH = fm.getHeight();
        int h = lineH * lines.size() + (noFix ? lineH : 0) + 8;
        int x = getWidth() - w - 22;
        int y = getHeight() - h - 10;
        g.setColor(new Color(0, 0, 0, 170));
        g.fillRoundRect(x - 6, y, w + 12, h, 8, 8);
        int ty = y + 4 + fm.getAscent();
        if (noFix) {
            g.setColor(p.alert());
            g.drawString("NO GPS", x, ty);
            ty += lineH;
        }
        g.setColor(p.cyan());
        for (String l : lines) {
            g.drawString(l, x, ty);
            ty += lineH;
        }
    }

    private Rectangle locationBoxBounds() {
        return new Rectangle(getWidth() - 280, getHeight() - 90, 280, 90);
    }

    private void drawBanner(Graphics2D g, String text) {
        g.setFont(getFont().deriveFont(Font.BOLD, 13f));
        FontMetrics fm = g.getFontMetrics();
        int w = fm.stringWidth(text) + 30;
        int x = (getWidth() - w) / 2;
        g.setColor(new Color(0x2E7D32));
        g.fillRect(x, 8, w, 28);
        g.setColor(Color.WHITE);
        g.drawString(text, x + 15, 8 + 19);
    }

    private static void centred(Graphics2D g, String s, int cx, int baseline) {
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
        return cam.pickEllipsoid(x, y);
    }

    /** Range and bearing from us to a point, for the status bar. */
    public Optional<Geodesy.Inverse> fromSelf(GeoPoint to) {
        GeoPoint me = self.position();
        return me == null ? Optional.empty() : Optional.of(Geodesy.inverse(me, to));
    }

    private final class Mouse extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent e) {
            requestFocusInWindow();
            dragFrom = e.getPoint();
            orbiting = SwingUtilities.isRightMouseButton(e) || SwingUtilities.isMiddleMouseButton(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            dragFrom = null;
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (dragFrom == null || controller == null) {
                return;
            }
            if (orbiting) {
                controller.orbit((e.getX() - dragFrom.x) * 0.25, -(e.getY() - dragFrom.y) * 0.25);
            } else {
                controller.pan(dragFrom.x, dragFrom.y, e.getX(), e.getY());
            }
            dragFrom = e.getPoint();
            pointerMoved(e);
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            pointerMoved(e);
        }

        @Override
        public void mouseExited(MouseEvent e) {
            pointerListeners.forEach(l -> l.pointer(Optional.empty()));
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            if (controller != null) {
                controller.zoom(Math.pow(1.25, e.getPreciseWheelRotation()), e.getX(), e.getY());
            }
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (!SwingUtilities.isLeftMouseButton(e)) {
                return;
            }
            if (controller != null && navClick(e.getPoint())) {
                return;
            }
            if (pick != null) {
                Optional<GeoPoint> g = geoAt(e.getX(), e.getY());
                if (g.isPresent()) {
                    Consumer<GeoPoint> done = pick;
                    cancelPick();
                    done.accept(g.get());
                }
                return;
            }
            if (self.position() == null && locationBoxBounds().contains(e.getPoint())) {
                armPick("Click on the map to set your location", self::setManualPosition);
                return;
            }
            for (int i = hits.size() - 1; i >= 0; i--) {
                if (hits.get(i).box().contains(e.getPoint())) {
                    store.select(hits.get(i).uid());
                    return;
                }
            }
            if (e.getClickCount() == 2 && controller != null) {
                controller.zoom(0.5, e.getX(), e.getY());
            } else {
                store.select(null);
            }
        }

        private boolean navClick(Point p) {
            if (navRing().contains(p)) {
                controller.resetHeading();
                return true;
            }
            for (int i = 0; i < 4; i++) {
                if (navButton(i).contains(p)) {
                    switch (i) {
                        case 0 -> controller.zoom(0.5, getWidth() / 2.0, getHeight() / 2.0);
                        case 1 -> controller.zoom(2.0, getWidth() / 2.0, getHeight() / 2.0);
                        case 2 -> controller.orbit(45, 0);
                        default -> {
                            if (controller.state().pitch() > -80) {
                                controller.resetTilt();
                            } else {
                                controller.orbit(0, 45);
                            }
                        }
                    }
                    return true;
                }
            }
            return false;
        }

        private void pointerMoved(MouseEvent e) {
            Optional<GeoPoint> g = geoAt(e.getX(), e.getY());
            pointerListeners.forEach(l -> l.pointer(g));
        }
    }
}
