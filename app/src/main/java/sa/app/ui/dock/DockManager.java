package sa.app.ui.dock;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import sa.app.ui.Icons;
import sa.app.ui.Palette;
import sa.app.ui.Theme;

/** Left, right and bottom docks with tabs, edge flaps, flyouts and panels in their own windows. */
public final class DockManager {

    /** Shortcut that moves a panel into its own window and back. */
    public static final KeyStroke DETACH_KEY = KeyStroke.getKeyStroke("ctrl E");
    /** Shortcut that makes a panel as big as possible and back. */
    public static final KeyStroke ENLARGE_KEY = KeyStroke.getKeyStroke("ctrl M");

    // Edge flap sizes in pixels: strip thickness, icon size, padding and the gap between flaps.
    private static final int FLAP_THICK = 28;
    private static final int FLAP_ICON = 16;
    private static final int FLAP_PAD = 6;
    private static final int FLAP_GAP = 8;

    private final Map<String, Pane> panes = new LinkedHashMap<>();
    private final Map<String, JComponent> built = new HashMap<>();
    private final Map<Pane.Side, SideDock> sides = new EnumMap<>(Pane.Side.class);
    private final List<BiConsumer<String, Boolean>> listeners = new ArrayList<>();
    private final Map<String, JDialog> floating = new HashMap<>();
    private final Map<String, Rectangle> floatBounds = new HashMap<>();
    private final Map<Pane.Side, List<String>> collapsed = new EnumMap<>(Pane.Side.class);
    private SideDock enlarged;
    private boolean autoHide;

    public DockManager() {
        for (Pane.Side s : Pane.Side.values()) {
            sides.put(s, new SideDock(s));
        }
    }

    public JComponent side(Pane.Side side) {
        return sides.get(side);
    }

    /** Registers a pane, optionally showing its flap before it first opens. */
    public void register(Pane pane, boolean flap) {
        panes.put(pane.id(), pane);
        if (flap) {
            sides.get(pane.side()).pin(pane.id());
        }
    }

    public void register(Pane pane) {
        register(pane, false);
    }

    public void addListener(BiConsumer<String, Boolean> l) {
        listeners.add(l);
    }

    public boolean isOpen(String id) {
        Pane p = panes.get(id);
        return p != null && (floating.containsKey(id) || sides.get(p.side()).open.contains(id));
    }

    /** Whether a pane is in its own window. */
    public boolean isDetached(String id) {
        return floating.containsKey(id);
    }

    /** Whether a pane is showing over the globe from its flap and hides on the next click elsewhere. */
    public boolean isFlyout(String id) {
        Pane p = pane(id);
        SideDock dock = sides.get(p.side());
        return id.equals(dock.shown) && dock.flyout;
    }

    /** Whether the dock holding a pane is as big as it can be. */
    public boolean isEnlarged(String id) {
        return enlarged != null && enlarged == sides.get(pane(id).side()) && id.equals(enlarged.shown);
    }

    /** Opens a pane or minimizes it to its flap. */
    public void toggle(String id) {
        setOpen(id, !isOpen(id));
    }

    public void setOpen(String id, boolean open) {
        Pane p = pane(id);
        SideDock dock = sides.get(p.side());
        if (open) {
            JDialog w = floating.get(id);
            if (w != null) {
                w.toFront();
            } else {
                dock.pin(id);
                dock.flyout = false;
                dock.open(p, content(p));
            }
        } else {
            dispose(id);
            dock.minimize(id);
        }
        listeners.forEach(l -> l.accept(id, open));
    }

    /** Shows a pane over the globe from its flap until a click lands elsewhere or it is pinned. */
    public void flyout(String id) {
        Pane p = pane(id);
        SideDock dock = sides.get(p.side());
        if (floating.containsKey(id) || dock.shown != null && !dock.flyout) {
            setOpen(id, true);
            return;
        }
        for (String other : List.copyOf(dock.open)) {
            if (!other.equals(id)) {
                setOpen(other, false);
            }
        }
        installAutoHide();
        dock.pin(id);
        dock.flyout = true;
        dock.open(p, content(p));
        listeners.forEach(l -> l.accept(id, true));
    }

    /** Pins a flyout so it stays open in its dock. */
    public void pinOpen(String id) {
        SideDock dock = sides.get(pane(id).side());
        if (dock.flyout && id.equals(dock.shown)) {
            dock.flyout = false;
            dock.showPane(id);
        }
    }

    /** Closes the pane and takes its flap away. */
    public void close(String id) {
        Pane p = pane(id);
        SideDock dock = sides.get(p.side());
        dispose(id);
        dock.minimize(id);
        dock.unpin(id);
        listeners.forEach(l -> l.accept(id, false));
    }

    /** Moves a pane out of its dock into its own window. */
    public void detach(String id) {
        Pane p = pane(id);
        if (floating.containsKey(id) || !isOpen(id)) {
            return;
        }
        SideDock dock = sides.get(p.side());
        Rectangle at = floatBounds.get(id);
        if (at == null) {
            Point screen = dock.frame.isShowing() ? dock.frame.getLocationOnScreen() : new Point(100, 100);
            at = new Rectangle(screen.x + 40, screen.y + 40, Math.max(320, dock.size),
                Math.max(360, Math.min(700, dock.frame.getHeight())));
        }
        Window owner = SwingUtilities.getWindowAncestor(dock);
        dock.minimize(id);
        JComponent content = content(p);
        JDialog w = new JDialog(owner, p.title());
        w.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        w.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                setOpen(id, false);
            }
        });
        Palette pal = Theme.palette();
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(pal.chrome());
        JLabel name = new JLabel(p.title(), Icons.get(p.icon(), 14, pal.icon()), JLabel.LEFT);
        name.setFont(name.getFont().deriveFont(Font.PLAIN, Theme.size(12f)));
        name.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        header.add(name, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 2));
        buttons.setOpaque(false);
        buttons.add(button("login", "Put this panel back into the frame (Ctrl+E)", () -> attach(id)));
        header.add(buttons, BorderLayout.EAST);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(pal.background());
        root.add(header, BorderLayout.NORTH);
        root.add(content, BorderLayout.CENTER);
        w.setContentPane(root);
        w.getRootPane().registerKeyboardAction(e -> attach(id), DETACH_KEY, JComponent.WHEN_IN_FOCUSED_WINDOW);
        w.setBounds(at);
        floating.put(id, w);
        w.setVisible(true);
    }

    /** Puts a pane that is in its own window back into its dock. */
    public void attach(String id) {
        if (!floating.containsKey(id)) {
            return;
        }
        Pane p = pane(id);
        dispose(id);
        SideDock dock = sides.get(p.side());
        dock.pin(id);
        dock.flyout = false;
        dock.open(p, content(p));
    }

    /** Makes the dock holding a pane as big as it can be, or back to its own size. */
    public void toggleEnlarged(String id) {
        SideDock dock = sides.get(pane(id).side());
        if (enlarged == dock) {
            enlarged = null;
        } else if (id.equals(dock.shown)) {
            dock.flyout = false;
            enlarged = dock;
        }
        sides.values().forEach(SideDock::refresh);
    }

    /** Minimizes every docked pane while a workspace fills the window, and reopens them afterward. */
    public void setCollapsed(boolean on) {
        if (on) {
            enlarged = null;
            for (SideDock d : sides.values()) {
                if (d.shown != null && !d.flyout && !collapsed.containsKey(d.side)) {
                    List<String> was = new ArrayList<>(d.open);
                    was.remove(d.shown);
                    was.add(d.shown);
                    collapsed.put(d.side, was);
                    was.forEach(o -> setOpen(o, false));
                }
            }
        } else {
            Map<Pane.Side, List<String>> again = new EnumMap<>(collapsed);
            collapsed.clear();
            again.values().forEach(ids -> ids.forEach(o -> setOpen(o, true)));
        }
    }

    /** Moves the pane holding the focus into its own window or back, returning false when no pane has it. */
    public boolean toggleDetachedFor(Component focus) {
        String id = paneHolding(focus);
        if (id == null) {
            return false;
        }
        if (floating.containsKey(id)) {
            attach(id);
        } else {
            detach(id);
        }
        return true;
    }

    /** Enlarges the docked pane holding the focus, returning false when no docked pane has it. */
    public boolean toggleEnlargedFor(Component focus) {
        String id = paneHolding(focus);
        if (id == null || floating.containsKey(id)) {
            return false;
        }
        toggleEnlarged(id);
        return true;
    }

    private String paneHolding(Component focus) {
        if (focus == null) {
            return null;
        }
        for (SideDock d : sides.values()) {
            if (d.shown != null && SwingUtilities.isDescendingFrom(focus, d.host)) {
                return d.shown;
            }
        }
        Window w = focus instanceof Window ww ? ww : SwingUtilities.getWindowAncestor(focus);
        return floating.entrySet().stream().filter(e -> e.getValue() == w).map(Map.Entry::getKey).findFirst()
            .orElse(null);
    }

    private JComponent content(Pane p) {
        return built.computeIfAbsent(p.id(), k -> p.content().get());
    }

    private void dispose(String id) {
        JDialog w = floating.remove(id);
        if (w != null) {
            floatBounds.put(id, w.getBounds());
            w.getContentPane().removeAll();
            w.dispose();
        }
    }

    // Hides a flyout when a press lands anywhere else in its window.
    private void installAutoHide() {
        if (autoHide) {
            return;
        }
        autoHide = true;
        Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (e.getID() == MouseEvent.MOUSE_PRESSED && e.getSource() instanceof Component c) {
                sides.values().forEach(d -> d.pressedAt(c));
            }
        }, AWTEvent.MOUSE_EVENT_MASK);
    }

    private Pane pane(String id) {
        Pane p = panes.get(id);
        if (p == null) {
            throw new IllegalArgumentException("no pane " + id);
        }
        return p;
    }

    private static JLabel button(String icon, String tip, Runnable action) {
        JLabel l = new JLabel(Icons.get(icon, 14, Theme.palette().textDim()));
        l.setToolTipText(tip);
        l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        l.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                action.run();
            }
        });
        sa.app.ui.Keys.clickable(l, action);
        return l;
    }

    private final class SideDock extends JPanel {
        private final Pane.Side side;
        private final JPanel flaps = new JPanel();
        private final JPanel frame = new JPanel(new BorderLayout());
        private final JPanel host = new JPanel(new BorderLayout());
        private final JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        private final JPanel windowButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 2));
        private final JPanel body = new JPanel(new CardLayout());
        private final Set<String> pinned = new LinkedHashSet<>();
        private final List<String> open = new ArrayList<>();
        private String shown;
        private boolean flyout;
        private int size;

        SideDock(Pane.Side side) {
            super(new BorderLayout());
            this.side = side;
            // Default dock widths.
            this.size = switch (side) {
                case BOTTOM -> 220;
                case LEFT -> 360;
                case RIGHT -> 440;
            };
            Palette p = Theme.palette();
            setBackground(p.chrome());
            boolean vertical = side != Pane.Side.BOTTOM;
            flaps.setLayout(new BoxLayout(flaps, vertical ? BoxLayout.Y_AXIS : BoxLayout.X_AXIS));
            flaps.setBackground(p.chrome());
            flaps.setBorder(BorderFactory.createEmptyBorder(2, 1, 2, 1));

            JPanel header = new JPanel(new BorderLayout());
            header.setBackground(p.chrome());
            tabs.setOpaque(false);
            header.add(tabs, BorderLayout.CENTER);
            windowButtons.setOpaque(false);
            header.add(windowButtons, BorderLayout.EAST);
            frame.add(header, BorderLayout.NORTH);
            JPanel bordered = new JPanel(new BorderLayout());
            bordered.setBorder(BorderFactory.createLineBorder(p.accent(), 1));
            bordered.setBackground(p.background());
            bordered.add(body, BorderLayout.CENTER);
            frame.add(bordered, BorderLayout.CENTER);
            frame.setVisible(false);

            JComponent grip = new Grip();
            host.add(frame, BorderLayout.CENTER);
            switch (side) {
                case LEFT -> {
                    host.add(grip, BorderLayout.EAST);
                    add(flaps, BorderLayout.WEST);
                }
                case RIGHT -> {
                    host.add(grip, BorderLayout.WEST);
                    add(flaps, BorderLayout.EAST);
                }
                case BOTTOM -> {
                    host.add(grip, BorderLayout.NORTH);
                    add(flaps, BorderLayout.SOUTH);
                }
            }
            add(host, BorderLayout.CENTER);
            addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    placeHost();
                }

                @Override
                public void componentMoved(ComponentEvent e) {
                    placeHost();
                }

                @Override
                public void componentShown(ComponentEvent e) {
                    placeHost();
                }

                @Override
                public void componentHidden(ComponentEvent e) {
                    placeHost();
                }
            });
        }

        // Rebuilds the header buttons for the shown pane's state.
        private void updateButtons() {
            windowButtons.removeAll();
            String id = shown;
            if (id != null) {
                windowButtons.add(button("open_in_new", "Disconnect this panel from the frame (Ctrl+E)",
                    () -> detach(id)));
                if (flyout) {
                    windowButtons.add(button("keep", "Pin this panel to keep it open", () -> pinOpen(id)));
                } else {
                    windowButtons.add(button("minimize", "Minimize", () -> setOpen(id, false)));
                }
                boolean big = enlarged == this;
                windowButtons.add(button(big ? "filter_none" : "crop_square",
                    big ? "Restore this panel to its size (Ctrl+M)" : "Make this panel as big as possible (Ctrl+M)",
                    () -> toggleEnlarged(id)));
            }
            windowButtons.revalidate();
            windowButtons.repaint();
        }

        void pin(String id) {
            if (pinned.add(id)) {
                rebuildFlaps();
            }
        }

        void unpin(String id) {
            if (pinned.remove(id)) {
                rebuildFlaps();
            }
        }

        private void rebuildFlaps() {
            flaps.removeAll();
            for (String id : pinned) {
                flaps.add(new Flap(panes.get(id)));
                JComponent gap = (JComponent) (side == Pane.Side.BOTTOM ? Box.createHorizontalStrut(FLAP_GAP)
                    : Box.createVerticalStrut(FLAP_GAP));
                gap.setAlignmentX(LEFT_ALIGNMENT);
                gap.setAlignmentY(TOP_ALIGNMENT);
                flaps.add(gap);
            }
            flaps.revalidate();
            flaps.repaint();
            revalidate();
        }

        void open(Pane p, JComponent content) {
            if (!open.contains(p.id())) {
                open.add(p.id());
                body.add(content, p.id());
            }
            showPane(p.id());
        }

        void minimize(String id) {
            if (!open.remove(id)) {
                return;
            }
            JComponent c = built.get(id);
            if (c != null) {
                body.remove(c);
            }
            showPane(open.isEmpty() ? null : open.get(open.size() - 1));
        }

        private void showPane(String id) {
            shown = id;
            if (id == null) {
                flyout = false;
                if (enlarged == this) {
                    enlarged = null;
                    sides.values().forEach(SideDock::refresh);
                }
            }
            tabs.removeAll();
            for (String o : open) {
                tabs.add(new Tab(panes.get(o)));
            }
            frame.setVisible(id != null);
            if (id != null) {
                ((CardLayout) body.getLayout()).show(body, id);
            }
            refresh();
        }

        void refresh() {
            updateButtons();
            placeHost();
            flaps.repaint();
            revalidate();
            repaint();
        }

        // Puts the dock's panel over the globe while it is a flyout, and back in the dock otherwise.
        private void placeHost() {
            JRootPane root = getRootPane();
            JLayeredPane layers = root == null ? null : root.getLayeredPane();
            boolean over = flyout && shown != null && layers != null && isShowing();
            Container was = host.getParent();
            if (over) {
                if (was != layers) {
                    if (was != null) {
                        was.remove(host);
                    }
                    layers.add(host, JLayeredPane.PALETTE_LAYER);
                }
                host.setBounds(flyoutBounds(layers));
                host.revalidate();
                layers.repaint();
            } else if (was != this) {
                if (was != null) {
                    was.remove(host);
                    was.repaint();
                }
                add(host, BorderLayout.CENTER);
                revalidate();
            }
        }

        private Rectangle flyoutBounds(JLayeredPane layers) {
            Point at = SwingUtilities.convertPoint(this, 0, 0, layers);
            return switch (side) {
                case LEFT -> new Rectangle(at.x + flaps.getWidth(), at.y, size, getHeight());
                case RIGHT -> new Rectangle(at.x + getWidth() - flaps.getWidth() - size, at.y, size, getHeight());
                case BOTTOM -> new Rectangle(at.x, at.y + getHeight() - flaps.getHeight() - size, getWidth(), size);
            };
        }

        // Hides the flyout when the press is in the same window but outside the flyout, its flaps and popups.
        void pressedAt(Component c) {
            String id = shown;
            if (!flyout || id == null || host.getParent() == this || c instanceof Window
                || SwingUtilities.isDescendingFrom(c, host) || SwingUtilities.isDescendingFrom(c, this)
                || SwingUtilities.getAncestorOfClass(JPopupMenu.class, c) != null
                || SwingUtilities.getWindowAncestor(c) != SwingUtilities.getWindowAncestor(this)) {
                return;
            }
            SwingUtilities.invokeLater(() -> {
                if (flyout && id.equals(shown)) {
                    setOpen(id, false);
                }
            });
        }

        // Room the open panel takes beside the flaps, which fills the space left when enlarged.
        private int extent() {
            if (shown == null || host.getParent() != this) {
                return 0;
            }
            Container parent = getParent();
            if (enlarged != this || parent == null) {
                return size;
            }
            if (side == Pane.Side.BOTTOM) {
                return Math.max(size, parent.getHeight() - flaps.getPreferredSize().height);
            }
            SideDock other = sides.get(side == Pane.Side.LEFT ? Pane.Side.RIGHT : Pane.Side.LEFT);
            int otherWidth = other.isVisible() ? other.getPreferredSize().width : 0;
            return Math.max(size, parent.getWidth() - otherWidth - flaps.getPreferredSize().width);
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension f = flaps.getPreferredSize();
            if (side == Pane.Side.BOTTOM) {
                return new Dimension(100, (pinned.isEmpty() ? 0 : f.height) + extent());
            }
            return new Dimension(f.width + extent(), 100);
        }

        // Pane tab with icon, title and close button.
        private final class Tab extends JPanel {
            Tab(Pane p) {
                super(new FlowLayout(FlowLayout.LEFT, 5, 2));
                boolean on = p.id().equals(shown);
                Palette pal = Theme.palette();
                setBackground(on ? pal.accent() : pal.backgroundLighter());
                JLabel name = new JLabel(p.title(), Icons.get(p.icon(), 14, on ? pal.onAccent() : pal.icon()), JLabel.LEFT);
                name.setForeground(on ? pal.onAccent() : pal.text());
                name.setFont(name.getFont().deriveFont(Font.PLAIN, Theme.size(12f)));
                JLabel x = new JLabel(Icons.get("close", 13, on ? pal.onAccent() : pal.textDim()));
                x.setToolTipText("Close " + p.title());
                x.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                x.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        close(p.id());
                    }
                });
                sa.app.ui.Keys.clickable(x, () -> close(p.id()));
                sa.app.ui.Keys.clickable(this, () -> showPane(p.id()));
                add(name);
                add(x);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        showPane(p.id());
                    }
                });
            }
        }

        // Edge flap with its icon first and its title after, turned to read upward on the left and right.
        private final class Flap extends JComponent {
            private final Pane pane;
            private boolean hover;

            Flap(Pane pane) {
                this.pane = pane;
                // Lined up on the strip's edge, since centered flaps beside zero-width gaps get half their width.
                setAlignmentX(LEFT_ALIGNMENT);
                setAlignmentY(TOP_ALIGNMENT);
                setToolTipText(pane.title());
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setFont(new JLabel().getFont().deriveFont(Font.PLAIN, Theme.size(13f)));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        press();
                    }

                    @Override
                    public void mouseEntered(MouseEvent e) {
                        hover = true;
                        repaint();
                    }

                    @Override
                    public void mouseExited(MouseEvent e) {
                        hover = false;
                        repaint();
                    }
                });
                sa.app.ui.Keys.clickable(this, () -> {
                    press();
                    SwingUtilities.invokeLater(() -> sa.app.ui.Keys.focusFirst(body));
                });
            }

            private void press() {
                if (pane.id().equals(shown)) {
                    setOpen(pane.id(), false);
                } else {
                    flyout(pane.id());
                }
            }

            @Override
            public Dimension getPreferredSize() {
                int len = FLAP_PAD + FLAP_ICON + FLAP_PAD + getFontMetrics(getFont()).stringWidth(pane.title()) + FLAP_PAD;
                return side == Pane.Side.BOTTOM ? new Dimension(len, FLAP_THICK) : new Dimension(FLAP_THICK, len);
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }

            @Override
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Palette p = Theme.palette();
                boolean on = pane.id().equals(shown) || floating.containsKey(pane.id());
                if (hover) {
                    g.setColor(p.backgroundLighter());
                    g.fillRoundRect(1, 1, getWidth() - 2, getHeight() - 2, 6, 6);
                }
                Color color = on ? p.accentBold() : p.text();
                Icon icon = Icons.get(pane.icon(), FLAP_ICON, color);
                g.setColor(color);
                g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics();
                // Baseline that centers the letters across the strip.
                int across = (FLAP_THICK + fm.getAscent() - fm.getDescent()) / 2;
                int iconAcross = (FLAP_THICK - FLAP_ICON) / 2;
                if (side == Pane.Side.BOTTOM) {
                    icon.paintIcon(this, g, FLAP_PAD, iconAcross);
                    g.drawString(pane.title(), FLAP_PAD + FLAP_ICON + FLAP_PAD, across);
                } else {
                    icon.paintIcon(this, g, iconAcross, FLAP_PAD);
                    g.rotate(-Math.PI / 2);
                    g.drawString(pane.title(), -(getHeight() - FLAP_PAD), across);
                }
                g.dispose();
            }
        }

        private final class Grip extends JComponent {
            private int start;
            private int startSize;

            Grip() {
                boolean bottom = side == Pane.Side.BOTTOM;
                setPreferredSize(new Dimension(4, 4));
                setCursor(Cursor.getPredefinedCursor(bottom ? Cursor.N_RESIZE_CURSOR : Cursor.E_RESIZE_CURSOR));
                MouseAdapter m = new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        start = bottom ? e.getYOnScreen() : e.getXOnScreen();
                        startSize = size;
                    }

                    @Override
                    public void mouseDragged(MouseEvent e) {
                        int now = bottom ? e.getYOnScreen() : e.getXOnScreen();
                        int d = now - start;
                        int grow = switch (side) {
                            case LEFT -> d;
                            case RIGHT, BOTTOM -> -d;
                        };
                        size = Math.max(160, Math.min(1000, startSize + grow));
                        if (enlarged == SideDock.this) {
                            enlarged = null;
                            sides.values().forEach(SideDock::refresh);
                        }
                        placeHost();
                        SideDock.this.revalidate();
                    }
                };
                addMouseListener(m);
                addMouseMotionListener(m);
            }

            @Override
            protected void paintComponent(Graphics g) {
                g.setColor(Theme.palette().chrome());
                g.fillRect(0, 0, getWidth(), getHeight());
            }
        }
    }
}
