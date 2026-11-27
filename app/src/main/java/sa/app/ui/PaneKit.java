package sa.app.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;

/** Building blocks for panes, so every pane has the same grammar. */
public final class PaneKit {

    private PaneKit() {
    }

    /** A vertical stack that scrolls as one; panes put their sections in it. */
    public static final class Stack extends JPanel implements Scrollable {
        public Stack() {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBackground(Theme.palette().background());
        }

        public Stack add(JComponent c) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            super.add(c);
            return this;
        }

        public JScrollPane scroller() {
            JScrollPane s = new JScrollPane(this);
            s.setBorder(null);
            s.getVerticalScrollBar().setUnitIncrement(16);
            return s;
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle r, int o, int d) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle r, int o, int d) {
            return 96;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    /** A collapsible section: a sand bar with its name and a chevron, then its body. */
    public static final class Section extends JPanel {
        private final JComponent body;
        private final JLabel chevron = new JLabel();
        private final JLabel title;
        private boolean open = true;

        public Section(String name, JComponent body) {
            super(new BorderLayout());
            this.body = body;
            setOpaque(false);
            JPanel bar = new JPanel(new BorderLayout()) {
                @Override
                protected void paintComponent(Graphics g0) {
                    Graphics2D g = (Graphics2D) g0;
                    Palette p = Theme.palette();
                    g.setPaint(new GradientPaint(0, 0, p.accent(), 0, getHeight(), p.accent().darker()));
                    g.fillRect(0, 0, getWidth(), getHeight());
                }
            };
            bar.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 6));
            title = new JLabel(name);
            title.setForeground(Theme.palette().onAccent());
            title.setFont(title.getFont().deriveFont(Font.BOLD, 12f));
            bar.add(title, BorderLayout.WEST);
            bar.add(chevron, BorderLayout.EAST);
            bar.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            bar.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    setOpen(!open);
                }
            });
            body.setBorder(BorderFactory.createEmptyBorder(4, 6, 8, 6));
            add(bar, BorderLayout.NORTH);
            add(body, BorderLayout.CENTER);
            setBorder(BorderFactory.createEmptyBorder(0, 0, 2, 0));
            setOpen(true);
        }

        public void setTitle(String t) {
            title.setText(t);
        }

        public void setOpen(boolean o) {
            open = o;
            body.setVisible(o);
            chevron.setIcon(Icons.get(o ? "keyboard_arrow_up" : "keyboard_arrow_down", 16, Theme.palette().onAccent()));
            revalidate();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    public static JPanel row(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        p.setOpaque(false);
        for (JComponent c : parts) {
            p.add(c);
        }
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    public static JPanel column() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setOpaque(false);
        return p;
    }

    public static JButton command(String text, String icon, Runnable action) {
        JButton b = new JButton(text, icon == null ? null : Icons.get(icon, 16));
        b.addActionListener(e -> action.run());
        return b;
    }

    public static JLabel hint(String text) {
        JLabel l = new JLabel("<html>" + text + "</html>");
        l.setForeground(Theme.palette().textDim());
        l.setFont(l.getFont().deriveFont(11f));
        return l;
    }

    public static Component gap(int h) {
        return Box.createVerticalStrut(h);
    }

    public static Color teamColor(String team) {
        return switch (team == null ? "" : team) {
            case "White" -> Color.WHITE;
            case "Yellow" -> new Color(0xFFFF00);
            case "Orange" -> new Color(0xFF8000);
            case "Magenta" -> new Color(0xFF00FF);
            case "Red" -> new Color(0xFF0000);
            case "Maroon" -> new Color(0x800000);
            case "Purple" -> new Color(0x800080);
            case "Dark Blue" -> new Color(0x00008B);
            case "Blue" -> new Color(0x0000FF);
            case "Teal" -> new Color(0x008080);
            case "Green" -> new Color(0x00FF00);
            case "Dark Green" -> new Color(0x006400);
            case "Brown" -> new Color(0xA52A2A);
            default -> Color.CYAN;
        };
    }
}
