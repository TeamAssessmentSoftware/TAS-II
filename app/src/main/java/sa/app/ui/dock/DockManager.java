package sa.app.ui.dock;

import java.awt.BasicStroke;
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
import java.util.List;
import java.util.Map;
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
 * Left and right docks. Every registered pane has a flap on its edge; open panes share the dock
 * with a sand title tab each, as TAKX shows them.
 */
public final class DockManager {

    private final Map<String, Pane> panes = new LinkedHashMap<>();
    private final Map<String, JComponent> built = new HashMap<>();
    private final Map<Pane.Side, SideDock> sides = new HashMap<>();
    private final List<BiConsumer<String, Boolean>> listeners = new ArrayList<>();

    public DockManager() {
        sides.put(Pane.Side.LEFT, new SideDock(Pane.Side.LEFT));
        sides.put(Pane.Side.RIGHT, new SideDock(Pane.Side.RIGHT));
    }

    public JComponent side(Pane.Side side) {
        return sides.get(side);
    }

    public void register(Pane pane) {
        panes.put(pane.id(), pane);
        sides.get(pane.side()).addFlap(pane);
    }

    public void addListener(BiConsumer<String, Boolean> l) {
        listeners.add(l);
    }

    public boolean isOpen(String id) {
        Pane p = panes.get(id);
        return p != null && sides.get(p.side()).open.contains(id);
    }

    public void toggle(String id) {
        setOpen(id, !isOpen(id));
    }

    public void setOpen(String id, boolean open) {
        Pane p = panes.get(id);
        if (p == null) {
            throw new IllegalArgumentException("no pane " + id);
        }
        SideDock dock = sides.get(p.side());
        if (open) {
            dock.open(p, built.computeIfAbsent(id, k -> p.content().get()));
        } else {
            dock.close(id);
        }
        listeners.forEach(l -> l.accept(id, open));
    }

    public List<String> openPanes() {
        List<String> out = new ArrayList<>();
        sides.values().forEach(s -> out.addAll(s.open));
        return out;
    }

    private final class SideDock extends JPanel {
        private final Pane.Side side;
        private final JPanel flaps = new JPanel();
        private final JPanel host = new JPanel(new BorderLayout());
        private final JPanel titles = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        private final JPanel body = new JPanel(new CardLayout());
        private final List<String> open = new ArrayList<>();
        private final Map<String, Flap> flapById = new HashMap<>();
        private String shown;
        private int width = 330;

        SideDock(Pane.Side side) {
            super(new BorderLayout());
            this.side = side;
            Palette p = Theme.palette();
            setBackground(p.chrome());
            flaps.setLayout(new BoxLayout(flaps, BoxLayout.Y_AXIS));
            flaps.setBackground(p.chrome());
            flaps.setBorder(BorderFactory.createEmptyBorder(2, 1, 2, 1));
            titles.setBackground(p.chrome());
            host.setBackground(p.background());
            host.add(titles, BorderLayout.NORTH);
            host.add(body, BorderLayout.CENTER);
            JComponent grip = new Grip();
            JPanel hostWithGrip = new JPanel(new BorderLayout());
            hostWithGrip.add(host, BorderLayout.CENTER);
            hostWithGrip.add(grip, side == Pane.Side.LEFT ? BorderLayout.EAST : BorderLayout.WEST);
            add(flaps, side == Pane.Side.LEFT ? BorderLayout.WEST : BorderLayout.EAST);
            add(hostWithGrip, BorderLayout.CENTER);
            hostWithGrip.setVisible(false);
        }

        void addFlap(Pane p) {
            Flap f = new Flap(p);
            flapById.put(p.id(), f);
            flaps.add(f);
            flaps.add(Box.createVerticalStrut(2));
        }

        void open(Pane p, JComponent content) {
            if (!open.contains(p.id())) {
                open.add(p.id());
                body.add(content, p.id());
            }
            showPane(p.id());
        }

        void close(String id) {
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
            titles.removeAll();
            for (String o : open) {
                titles.add(new TitleTab(panes.get(o)));
            }
            JComponent hostWithGrip = (JComponent) getComponent(1);
            hostWithGrip.setVisible(id != null);
            if (id != null) {
                ((CardLayout) body.getLayout()).show(body, id);
            }
            flapById.values().forEach(Flap::repaint);
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            Dimension flapSize = flaps.getPreferredSize();
            return new Dimension(flapSize.width + (shown == null ? 0 : width), 100);
        }

        private final class TitleTab extends JPanel {
            TitleTab(Pane p) {
                super(new FlowLayout(FlowLayout.LEFT, 4, 2));
                boolean on = p.id().equals(shown);
                Palette pal = Theme.palette();
                setBackground(on ? pal.accent() : pal.backgroundLighter());
                JLabel name = new JLabel(p.title(), Icons.get(p.icon(), 14, on ? pal.onAccent() : pal.icon()), JLabel.LEFT);
                name.setForeground(on ? pal.onAccent() : pal.text());
                name.setFont(name.getFont().deriveFont(Font.BOLD, 12f));
                JLabel close = new JLabel(Icons.get("close", 14, on ? pal.onAccent() : pal.textDim()));
                close.setToolTipText("Close " + p.title());
                close.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                close.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        setOpen(p.id(), false);
                    }
                });
                add(name);
                add(close);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        showPane(p.id());
                    }
                });
            }
        }

        // vertical tab with the pane's icon and its name turned on its side
        private final class Flap extends JComponent {
            private final Pane pane;

            Flap(Pane pane) {
                this.pane = pane;
                setToolTipText(pane.title());
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setFont(new JLabel().getFont().deriveFont(11f));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        if (pane.id().equals(shown)) {
                            setOpen(pane.id(), false);
                        } else {
                            setOpen(pane.id(), true);
                        }
                    }
                });
            }

            @Override
            public Dimension getPreferredSize() {
                FontMetrics fm = getFontMetrics(getFont());
                return new Dimension(22, 26 + fm.stringWidth(pane.title()));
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
                boolean isOpen = open.contains(pane.id());
                if (on) {
                    g.setColor(p.backgroundLighter());
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
                Icon icon = Icons.get(pane.icon(), 14, on ? p.accentBold() : p.icon());
                icon.paintIcon(this, g, (getWidth() - 14) / 2, 4);
                g.setColor(on ? p.accentBold() : isOpen ? p.accent() : p.text());
                g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics();
                g.rotate(-Math.PI / 2);
                g.drawString(pane.title(), -(getHeight() - 2), (getWidth() + fm.getAscent()) / 2 - 2);
                g.dispose();
            }
        }

        // drag to resize the dock
        private final class Grip extends JComponent {
            private int startX;
            private int startW;

            Grip() {
                setPreferredSize(new Dimension(4, 10));
                setCursor(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR));
                MouseAdapter m = new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent e) {
                        startX = e.getXOnScreen();
                        startW = width;
                    }

                    @Override
                    public void mouseDragged(MouseEvent e) {
                        int dx = e.getXOnScreen() - startX;
                        width = Math.max(220, Math.min(900, startW + (side == Pane.Side.LEFT ? dx : -dx)));
                        SideDock.this.revalidate();
                    }
                };
                addMouseListener(m);
                addMouseMotionListener(m);
            }

            @Override
            protected void paintComponent(Graphics g) {
                ((Graphics2D) g).setStroke(new BasicStroke(1));
                g.setColor(Theme.palette().line());
                g.fillRect(0, 0, getWidth(), getHeight());
            }
        }
    }
}
