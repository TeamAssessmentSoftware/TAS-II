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

/** Shared building blocks for panes. */
public final class PaneKit {

    private PaneKit() {
    }

    /** Vertical stack of sections that scrolls as one. */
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

    /** Collapsible section with a title bar. */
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
            title.setFont(title.getFont().deriveFont(Font.BOLD, Theme.size(12f)));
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
            chevron.setIcon(Icons.get(o ? "keyboard_double_arrow_up" : "keyboard_double_arrow_down", 16, Theme.palette().onAccent()));
            revalidate();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    public static final String LATER = "Not built yet";

    /** Makes a pane toolbar button, grayed when it has no action. */
    public static JButton tool(String icon, String label, String tip, Runnable action) {
        JButton b = new JButton(label, Icons.get(icon, label == null ? 18 : 22));
        b.setToolTipText(action == null ? tip + ". " + LATER : tip);
        b.putClientProperty(com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE,
            com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        b.setFocusable(false);
        if (label != null) {
            b.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
            b.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
            b.setFont(b.getFont().deriveFont(Theme.size(12f)));
        }
        if (action == null) {
            b.setEnabled(false);
        } else {
            b.addActionListener(e -> action.run());
        }
        return b;
    }

    public static JPanel toolbar(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
        p.setOpaque(false);
        for (JComponent c : parts) {
            p.add(c);
        }
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    /** Builds an empty table with the given columns. */
    public static JScrollPane table(String... columns) {
        javax.swing.JTable t = new javax.swing.JTable(new javax.swing.table.DefaultTableModel(columns, 0));
        t.setFillsViewportHeight(true);
        JScrollPane s = new JScrollPane(t);
        s.setBorder(BorderFactory.createLineBorder(Theme.palette().line()));
        s.setAlignmentX(Component.LEFT_ALIGNMENT);
        return s;
    }

    /** Lays out a pane with an optional toolbar on top and content below. */
    public static JPanel pane(JComponent top, JComponent center) {
        // Columns of rows sit at the top, while tables fill the pane.
        if (center instanceof JPanel col && col.getLayout() instanceof javax.swing.BoxLayout) {
            JPanel holder = new JPanel(new BorderLayout());
            holder.setOpaque(false);
            holder.add(col, BorderLayout.NORTH);
            center = holder;
        }
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.palette().background());
        p.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        if (top != null) {
            p.add(top, BorderLayout.NORTH);
        }
        if (center != null) {
            p.add(center, BorderLayout.CENTER);
        }
        return p;
    }

    /** One row of controls, capped at its preferred height. */
    public static JPanel row(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        p.setOpaque(false);
        for (JComponent c : parts) {
            p.add(c);
        }
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    /** Row whose growing controls share the pane's width. */
    public static JPanel stretch(JComponent[] grow, JComponent... fixed) {
        return stretch(null, grow, fixed);
    }

    /** Same as stretch with a leading label. */
    public static JPanel stretch(JComponent lead, JComponent[] grow, JComponent... fixed) {
        JPanel p = new JPanel(new java.awt.GridBagLayout()) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        p.setOpaque(false);
        java.awt.GridBagConstraints c = new java.awt.GridBagConstraints();
        c.insets = new java.awt.Insets(2, 2, 2, 2);
        c.fill = java.awt.GridBagConstraints.HORIZONTAL;
        if (lead != null) {
            p.add(lead, c);
        }
        for (JComponent g : grow) {
            c.weightx = 1;
            // Small preferred width so the shared width decides.
            g.setPreferredSize(new Dimension(40, g.getPreferredSize().height));
            p.add(g, c);
        }
        c.weightx = 0;
        for (JComponent f : fixed) {
            p.add(f, c);
        }
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    /** Row of buttons aligned right. */
    public static JPanel trailing(JComponent... parts) {
        JPanel p = row(parts);
        ((FlowLayout) p.getLayout()).setAlignment(FlowLayout.RIGHT);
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
        JLabel l = PlainLabelUI.html("<html>" + text + "</html>");
        l.setForeground(Theme.palette().textDim());
        l.setFont(l.getFont().deriveFont(Theme.size(12f)));
        return l;
    }

    /** Hint text that wraps at a width in pixels, for dialogs that have no other width limit. */
    public static JLabel hint(String text, int width) {
        JLabel l = PlainLabelUI.html("<html><body style='width:" + Math.round(width * Theme.size(12f) / 12f) + "px'>"
            + text + "</body></html>");
        l.setForeground(Theme.palette().textDim());
        l.setFont(l.getFont().deriveFont(Theme.size(12f)));
        return l;
    }

    /** Link button that opens a web page, or copies the address when no browser opens. */
    public static JButton link(String text, String url) {
        JButton b = new JButton(text);
        b.putClientProperty(com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE,
            com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE_BORDERLESS);
        b.setMargin(new java.awt.Insets(1, 2, 1, 2));
        b.setForeground(Theme.palette().cyan());
        b.setFont(b.getFont().deriveFont(Theme.size(12f)));
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setToolTipText(url);
        b.addActionListener(e -> Thread.ofVirtual().start(() -> {
            try {
                Browser.open(url);
            } catch (java.io.IOException | RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(PaneKit.class).info("could not open {}: {}", url, ex.toString());
                javax.swing.SwingUtilities.invokeLater(() -> {
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new java.awt.datatransfer.StringSelection(url), null);
                    b.setText("No browser opened; address copied");
                });
            }
        }));
        return b;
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

    /** Moves keyboard focus to a field once the dialog holding it opens. */
    public static void focusWhenShown(JComponent field) {
        field.addAncestorListener(new javax.swing.event.AncestorListener() {
            @Override
            public void ancestorAdded(javax.swing.event.AncestorEvent e) {
                javax.swing.SwingUtilities.invokeLater(field::requestFocusInWindow);
            }

            @Override
            public void ancestorRemoved(javax.swing.event.AncestorEvent e) {
            }

            @Override
            public void ancestorMoved(javax.swing.event.AncestorEvent e) {
            }
        });
    }
}
