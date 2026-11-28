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
            chevron.setIcon(Icons.get(o ? "keyboard_double_arrow_up" : "keyboard_double_arrow_down", 16, Theme.palette().onAccent()));
            revalidate();
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    public static final String LATER = "Not built yet";

    /**
     * Makes the buttons along the top of a pane, like Maps' Add, Delete, Go To and Properties.
     * With a label the icon sits over the text, as TAKX draws them; a null action greys the button
     * and its tooltip says the feature is still to come.
     */
    public static JButton tool(String icon, String label, String tip, Runnable action) {
        JButton b = new JButton(label, Icons.get(icon, label == null ? 18 : 22));
        b.setToolTipText(action == null ? tip + ". " + LATER : tip);
        b.putClientProperty(com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE,
            com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        b.setFocusable(false);
        if (label != null) {
            b.setVerticalTextPosition(javax.swing.SwingConstants.BOTTOM);
            b.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);
            b.setFont(b.getFont().deriveFont(12f));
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

    /** Builds the column-headed tables TAKX panes list things in (Routes, Files, Media); starts empty. */
    public static JScrollPane table(String... columns) {
        javax.swing.JTable t = new javax.swing.JTable(new javax.swing.table.DefaultTableModel(columns, 0));
        t.setFillsViewportHeight(true);
        JScrollPane s = new JScrollPane(t);
        s.setBorder(BorderFactory.createLineBorder(Theme.palette().line()));
        s.setAlignmentX(Component.LEFT_ALIGNMENT);
        return s;
    }

    /** Lays out a whole pane: its toolbar (if any) across the top and its main content filling the rest. */
    public static JPanel pane(JComponent top, JComponent centre) {
        // a plain column of rows sits at the top; tables and scroll panes fill the pane
        if (centre instanceof JPanel col && col.getLayout() instanceof javax.swing.BoxLayout) {
            JPanel holder = new JPanel(new BorderLayout());
            holder.setOpaque(false);
            holder.add(col, BorderLayout.NORTH);
            centre = holder;
        }
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.palette().background());
        p.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        if (top != null) {
            p.add(top, BorderLayout.NORTH);
        }
        if (centre != null) {
            p.add(centre, BorderLayout.CENTER);
        }
        return p;
    }

    /**
     * One line of controls in a pane. Its height is capped at what it needs, so a column of rows packs
     * at the top of the pane instead of spreading over its whole height.
     */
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

    /**
     * A line whose controls share the pane's full width, the way TAKX stretches its text fields and
     * drop-downs. Controls listed in fixed keep their own width (buttons such as Clear).
     */
    public static JPanel stretch(JComponent[] grow, JComponent... fixed) {
        return stretch(null, grow, fixed);
    }

    /** As stretch, with a fixed-width label in front, such as "Unit type". */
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
            // a narrow preferred width, so the shared width decides and placeholders are not cut short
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

    /** A line of buttons pushed to the right edge, as TAKX places OK and Cancel. */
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
        l.setFont(l.getFont().deriveFont(11f));
        return l;
    }

    /**
     * A link that opens a web page in the browser, such as where to get a map key in Tool Preferences. Where
     * no browser can be opened it copies the address and says so.
     */
    public static JButton link(String text, String url) {
        JButton b = new JButton(text);
        b.putClientProperty(com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE,
            com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE_BORDERLESS);
        b.setMargin(new java.awt.Insets(1, 2, 1, 2));
        b.setForeground(Theme.palette().cyan());
        b.setFont(b.getFont().deriveFont(11f));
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
}
