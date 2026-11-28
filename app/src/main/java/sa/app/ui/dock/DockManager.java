package sa.app.ui.dock;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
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
import javax.swing.JLabel;
import javax.swing.JPanel;
import sa.app.ui.Icons;
import sa.app.ui.Palette;
import sa.app.ui.Theme;

/**
 * Left, right and bottom docks, behaving as TAKX's do: open panes sit in a sand frame with a tab
 * each; a pane that has been opened keeps a flap on its edge; minimising leaves the flap, the tab's
 * close button removes it.
 */
public final class DockManager {

    private final Map<String, Pane> panes = new LinkedHashMap<>();
    private final Map<String, JComponent> built = new HashMap<>();
    private final Map<Pane.Side, SideDock> sides = new HashMap<>();
    private final List<BiConsumer<String, Boolean>> listeners = new ArrayList<>();

    public DockManager() {
        for (Pane.Side s : Pane.Side.values()) {
            sides.put(s, new SideDock(s));
        }
    }

    public JComponent side(Pane.Side side) {
        return sides.get(side);
    }

    /** {@code flap} shows the pane's flap before it is first opened, as TAKX does for Overlays and Maps. */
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
        return p != null && sides.get(p.side()).open.contains(id);
    }

    /** The ribbon's toggle: opens, or minimises to the flap. */
    public void toggle(String id) {
        setOpen(id, !isOpen(id));
    }

    public void setOpen(String id, boolean open) {
        Pane p = pane(id);
        SideDock dock = sides.get(p.side());
        if (open) {
            dock.pin(id);
            dock.open(p, built.computeIfAbsent(id, k -> p.content().get()));
        } else {
            dock.minimise(id);
        }
        listeners.forEach(l -> l.accept(id, open));
    }

    /** Closes the pane and takes its flap away. */
    public void close(String id) {
        Pane p = pane(id);
        SideDock dock = sides.get(p.side());
        dock.minimise(id);
        dock.unpin(id);
        listeners.forEach(l -> l.accept(id, false));
    }

    private Pane pane(String id) {
        Pane p = panes.get(id);
        if (p == null) {
            throw new IllegalArgumentException("no pane " + id);
        }
        return p;
    }

    private final class SideDock extends JPanel {
        private final Pane.Side side;
        private final JPanel flaps = new JPanel();
        private final JPanel frame = new JPanel(new BorderLayout());
        private final JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        private final JPanel body = new JPanel(new CardLayout());
        private final Set<String> pinned = new LinkedHashSet<>();
        private final List<String> open = new ArrayList<>();
        private String shown;
        private int size;

        SideDock(Pane.Side side) {
            super(new BorderLayout());
            this.side = side;
            // TAKX's opening widths at 1920 px: left docks 360, right docks 440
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
            JPanel windowButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 3, 2));
            windowButtons.setOpaque(false);
            windowButtons.add(windowButton("open_in_new", "Float (not available yet)", null));
            windowButtons.add(windowButton("minimize", "Minimise", () -> {
                if (shown != null) {
                    setOpen(shown, false);
                }
            }));
            windowButtons.add(windowButton("crop_square", "Maximise (not available yet)", null));
            header.add(windowButtons, BorderLayout.EAST);
            frame.add(header, BorderLayout.NORTH);
            JPanel bordered = new JPanel(new BorderLayout());
            bordered.setBorder(BorderFactory.createLineBorder(p.accent(), 1));
            bordered.setBackground(p.background());
            bordered.add(body, BorderLayout.CENTER);
            frame.add(bordered, BorderLayout.CENTER);
            frame.setVisible(false);

            JComponent grip = new Grip();
            JPanel host = new JPanel(new BorderLayout());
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
        }

        private JLabel windowButton(String icon, String tip, Runnable action) {
            JLabel l = new JLabel(Icons.get(icon, 14, action == null ? Theme.palette().line() : Theme.palette().textDim()));
            l.setToolTipText(tip);
            if (action != null) {
                l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                l.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        action.run();
                    }
                });
            }
            return l;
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
                flaps.add(side == Pane.Side.BOTTOM ? Box.createHorizontalStrut(4) : Box.createVerticalStrut(2));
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

        void minimise(String id) {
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
            tabs.removeAll();
            for (String o : open) {
                tabs.add(new Tab(panes.get(o)));
            }
            frame.setVisible(id != null);
            if (id != null) {
                ((CardLayout) body.getLayout()).show(body, id);
            }
            flaps.repaint();
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension f = flaps.getPreferredSize();
            if (side == Pane.Side.BOTTOM) {
                return new Dimension(100, (pinned.isEmpty() ? 0 : f.height) + (shown == null ? 0 : size));
            }
            return new Dimension(f.width + (shown == null ? 0 : size), 100);
        }

        // sand tab with icon, title and close, as on TAKX panes
        private final class Tab extends JPanel {
            Tab(Pane p) {
                super(new FlowLayout(FlowLayout.LEFT, 5, 2));
                boolean on = p.id().equals(shown);
                Palette pal = Theme.palette();
                setBackground(on ? pal.accent() : pal.backgroundLighter());
                JLabel name = new JLabel(p.title(), Icons.get(p.icon(), 14, on ? pal.onAccent() : pal.icon()), JLabel.LEFT);
                name.setForeground(on ? pal.onAccent() : pal.text());
                name.setFont(name.getFont().deriveFont(Font.PLAIN, 12f));
                JLabel x = new JLabel(Icons.get("close", 13, on ? pal.onAccent() : pal.textDim()));
                x.setToolTipText("Close " + p.title());
                x.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                x.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        close(p.id());
                    }
                });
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

        // the edge tab: icon and name, turned on its side for the left and right docks
        private final class Flap extends JComponent {
            private final Pane pane;

            Flap(Pane pane) {
                this.pane = pane;
                setToolTipText(pane.title());
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setFont(new JLabel().getFont().deriveFont(12f));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        setOpen(pane.id(), !pane.id().equals(shown));
                    }
                });
            }

            @Override
            public Dimension getPreferredSize() {
                FontMetrics fm = getFontMetrics(getFont());
                int len = 24 + fm.stringWidth(pane.title());
                return side == Pane.Side.BOTTOM ? new Dimension(len, 20) : new Dimension(20, len);
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }

            @Override
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Palette p = Theme.palette();
                boolean on = pane.id().equals(shown);
                Icon icon = Icons.get(pane.icon(), 14, on ? p.accentBold() : p.icon());
                g.setColor(on ? p.accentBold() : p.text());
                g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics();
                if (side == Pane.Side.BOTTOM) {
                    icon.paintIcon(this, g, 2, 3);
                    g.drawString(pane.title(), 20, (getHeight() + fm.getAscent()) / 2 - 2);
                } else {
                    icon.paintIcon(this, g, 3, 3);
                    g.rotate(-Math.PI / 2);
                    g.drawString(pane.title(), -(getHeight() - 2), (getWidth() + fm.getAscent()) / 2 - 2);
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
