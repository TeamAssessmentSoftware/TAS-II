package sa.app.ui.ribbon;

import com.formdev.flatlaf.FlatClientProperties;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.AbstractButton;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import sa.app.ui.Icons;
import sa.app.ui.Keys;
import sa.app.ui.Palette;
import sa.app.ui.Theme;

/** Ribbon of tabs and buttons along the top of the window. */
public final class Ribbon extends JPanel {

    private static final int ICON = 30;

    private final JPanel tabStrip = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
    private final JPanel cards = new JPanel(new CardLayout());
    private final Map<String, TabLabel> tabs = new LinkedHashMap<>();
    private final Map<String, JPanel> rows = new LinkedHashMap<>();
    private final Map<String, List<AbstractButton>> byId = new LinkedHashMap<>();
    private String selected;

    public Ribbon(JComponent appMenuButton, JComponent trailing) {
        super(new BorderLayout());
        Palette p = Theme.palette();
        setBackground(p.chrome());
        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(p.chrome());
        tabStrip.setOpaque(false);
        top.add(appMenuButton, BorderLayout.WEST);
        top.add(tabStrip, BorderLayout.CENTER);
        if (trailing != null) {
            top.add(trailing, BorderLayout.EAST);
        }
        add(top, BorderLayout.NORTH);
        cards.setBackground(p.chrome());
        cards.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, p.line()));
        add(cards, BorderLayout.CENTER);
    }

    public Tab tab(String name) {
        if (!tabs.containsKey(name)) {
            TabLabel label = new TabLabel(name);
            tabs.put(name, label);
            tabStrip.add(label);
            JPanel row = new JPanel();
            row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
            row.setBackground(Theme.palette().chrome());
            row.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
            rows.put(name, row);
            JScrollPane scroll = new JScrollPane(row, ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED) {
                // Leaves room for the scrollbar under the buttons.
                @Override
                public Dimension getPreferredSize() {
                    javax.swing.JScrollBar b = getHorizontalScrollBar();
                    return new Dimension(super.getPreferredSize().width,
                        row.getPreferredSize().height + (b.isVisible() ? b.getPreferredSize().height : 0));
                }
            };
            scroll.setBorder(null);
            // Thicker scrollbar with a visible thumb.
            javax.swing.JScrollBar bar = scroll.getHorizontalScrollBar();
            bar.setPreferredSize(new Dimension(0, 12));
            bar.putClientProperty("FlatLaf.style", "width: 12; thumbArc: 999; thumbInsets: 2,2,2,2;"
                + " thumb: #8a8a8a; hoverThumbColor: #b0b0b0; pressedThumbColor: #d0d0d0; track: #262626");
            // About one button per wheel notch.
            bar.setUnitIncrement(30);
            // Resizes the ribbon when the scrollbar appears or hides.
            bar.addComponentListener(new java.awt.event.ComponentAdapter() {
                @Override
                public void componentShown(java.awt.event.ComponentEvent e) {
                    javax.swing.SwingUtilities.invokeLater(Ribbon.this::revalidate);
                }

                @Override
                public void componentHidden(java.awt.event.ComponentEvent e) {
                    javax.swing.SwingUtilities.invokeLater(Ribbon.this::revalidate);
                }
            });
            scroll.getViewport().setBackground(Theme.palette().chrome());
            cards.add(scroll, name);
            if (selected == null) {
                select(name);
            }
        }
        return new Tab(name);
    }

    public void select(String name) {
        selected = name;
        ((CardLayout) cards.getLayout()).show(cards, name);
        tabs.values().forEach(TabLabel::repaint);
    }

    /** Opens a tab by its place and puts the focus on it. */
    public void focusTab(int index) {
        List<String> names = List.copyOf(tabs.keySet());
        if (index >= 0 && index < names.size()) {
            select(names.get(index));
            tabs.get(selected).requestFocusInWindow();
        }
    }

    public void focusSelectedTab() {
        tabs.get(selected).requestFocusInWindow();
    }

    private void arrows(AbstractButton b) {
        Keys.bind(b, "LEFT", b::transferFocusBackward);
        Keys.bind(b, "RIGHT", b::transferFocus);
        Keys.bind(b, "UP", this::focusSelectedTab);
    }

    public String selectedTab() {
        return selected;
    }

    /** Lights or dims every toggle registered under id, without firing its action. */
    public void setLit(String id, boolean lit) {
        for (AbstractButton b : byId.getOrDefault(id, List.of())) {
            if (b instanceof JToggleButton t && t.isSelected() != lit) {
                t.setSelected(lit);
            }
        }
    }

    public void setEnabled(String id, boolean enabled) {
        for (AbstractButton b : byId.getOrDefault(id, List.of())) {
            b.setEnabled(enabled);
        }
    }

    /** Shows a picture instead of the themed symbol on every button registered under id. */
    public void setIcon(String id, javax.swing.Icon icon) {
        for (AbstractButton b : byId.getOrDefault(id, List.of())) {
            b.setIcon(icon);
            b.setDisabledIcon(null);
        }
    }

    /** Shows a picture and its disabled form on every button registered under id. */
    public void setIcon(String id, javax.swing.Icon icon, javax.swing.Icon disabled) {
        for (AbstractButton b : byId.getOrDefault(id, List.of())) {
            b.setIcon(icon);
            b.setDisabledIcon(disabled);
        }
    }

    /** Runs an action when a button registered under id is right clicked. */
    public void onRightClick(String id, Runnable action) {
        for (AbstractButton b : byId.getOrDefault(id, List.of())) {
            b.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseReleased(java.awt.event.MouseEvent e) {
                    if (javax.swing.SwingUtilities.isRightMouseButton(e) && b.isEnabled() && b.contains(e.getPoint())) {
                        action.run();
                    }
                }
            });
        }
    }

    /** Adds buttons to one tab, left to right. */
    public final class Tab {
        private final String name;

        private Tab(String name) {
            this.name = name;
        }

        public Tab button(String id, String label, String icon, String tip, Runnable action) {
            JButton b = new JButton();
            style(b, label, icon, tip);
            b.addActionListener(e -> action.run());
            arrows(b);
            put(id, b);
            return this;
        }

        /** Adds a toggle button that passes its new state to the action. */
        public Tab toggle(String id, String label, String icon, String tip, Consumer<Boolean> action) {
            JToggleButton b = new JToggleButton();
            style(b, label, icon, tip);
            b.addActionListener(e -> action.accept(b.isSelected()));
            arrows(b);
            put(id, b);
            return this;
        }

        /** Adds a split button with a main action and a menu arrow. */
        public Tab split(String id, String label, String icon, String tip, Runnable action, Supplier<JPopupMenu> menu) {
            JButton b = new JButton();
            style(b, label, icon, tip);
            b.addActionListener(e -> action.run());
            arrows(b);
            JButton arrow = new JButton(Icons.get("keyboard_arrow_down", 14, Theme.palette().textDim()));
            arrow.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
            Keys.tabOnly(arrow);
            arrows(arrow);
            arrow.setToolTipText(tip);
            arrow.setMargin(new java.awt.Insets(0, 0, 0, 0));
            arrow.addActionListener(e -> menu.get().show(arrow, 0, arrow.getHeight()));
            JPanel pair = new JPanel();
            pair.setOpaque(false);
            pair.setLayout(new BoxLayout(pair, BoxLayout.X_AXIS));
            pair.add(b);
            pair.add(arrow);
            byId.computeIfAbsent(id, k -> new ArrayList<>()).add(b);
            rows.get(name).add(pair);
            return this;
        }

        /** Adds a button that opens a menu. */
        public Tab menu(String id, String label, String icon, String tip, Supplier<JPopupMenu> menu) {
            split(id, label, icon, tip, () -> { }, menu);
            List<AbstractButton> list = byId.get(id);
            AbstractButton b = list.get(list.size() - 1);
            for (var l : b.getActionListeners()) {
                b.removeActionListener(l);
            }
            b.addActionListener(e -> menu.get().show(b, 0, b.getHeight()));
            return this;
        }

        public Tab separator() {
            JComponent sep = new JComponent() {
                @Override
                protected void paintComponent(Graphics g) {
                    g.setColor(Theme.palette().line());
                    g.drawLine(getWidth() / 2, 6, getWidth() / 2, getHeight() - 6);
                }
            };
            Dimension d = new Dimension(13, 56);
            sep.setPreferredSize(d);
            sep.setMaximumSize(d);
            rows.get(name).add(sep);
            return this;
        }

        /** Removes every button registered under id from this tab. */
        public Tab remove(String id) {
            List<AbstractButton> list = byId.remove(id);
            if (list != null) {
                JPanel row = rows.get(name);
                for (AbstractButton b : list) {
                    row.remove(b.getParent() == row ? b : b.getParent());
                }
                row.revalidate();
                row.repaint();
            }
            return this;
        }

        private void put(String id, AbstractButton b) {
            byId.computeIfAbsent(id, k -> new ArrayList<>()).add(b);
            rows.get(name).add(b);
        }
    }

    private static void style(AbstractButton b, String label, String icon, String tip) {
        b.setIcon(Icons.get(icon, ICON));
        b.setDisabledIcon(Icons.get(icon, ICON, Theme.palette().line()));
        b.setText(label);
        b.setToolTipText(tip);
        b.setVerticalTextPosition(SwingConstants.BOTTOM);
        b.setHorizontalTextPosition(SwingConstants.CENTER);
        b.setFont(b.getFont().deriveFont(Font.PLAIN, Theme.size(12f)));
        Keys.tabOnly(b);
        b.setMargin(new java.awt.Insets(2, 5, 2, 5));
        b.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        b.putClientProperty(FlatClientProperties.STYLE,
            "selectedBackground: " + Palette.hex(Theme.palette().line()) + "; toolbar.hoverBackground: "
                + Palette.hex(Theme.palette().backgroundLighter()));
    }

    private final class TabLabel extends JLabel {
        private final String name;

        TabLabel(String name) {
            super(name);
            this.name = name;
            setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(getFont().deriveFont(Theme.size(13f)));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    select(TabLabel.this.name);
                }
            });
            Keys.clickable(this, () -> {
                select(name);
                Keys.focusFirst(rows.get(name));
            });
            Keys.bind(this, "DOWN", () -> {
                select(name);
                Keys.focusFirst(rows.get(name));
            });
            Keys.bind(this, "LEFT", () -> focusTab(place() - 1));
            Keys.bind(this, "RIGHT", () -> focusTab(place() + 1));
        }

        private int place() {
            return List.copyOf(tabs.keySet()).indexOf(name);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Palette p = Theme.palette();
            boolean on = name.equals(selected);
            setForeground(p.text());
            if (on) {
                // Lighter bar under the open tab.
                g.setColor(p.line().brighter());
                g.fillRect(0, getHeight() - 2, getWidth(), 2);
            }
            super.paintComponent(g);
        }
    }

    /** The square button at the far left that opens the application menu. */
    public static JButton appMenuButton(Supplier<JPopupMenu> menu) {
        JButton b = new JButton(Icons.get("menu", 18));
        b.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        Keys.tabOnly(b);
        b.setToolTipText("Application menu");
        b.addActionListener(e -> menu.get().show(b, 0, b.getHeight()));
        return b;
    }

}
