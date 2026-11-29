package sa.app.ui;

import com.formdev.flatlaf.FlatClientProperties;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.Timer;
import sa.core.coord.CoordFormat;

/** Status bar with traffic lights, messages, clock and network status. */
public final class StatusBar extends JPanel {

    /** TAK network state shown in the status bar. */
    public enum Network { NONE, UP, DOWN }

    private final Light tx = new Light();
    private final Light rx = new Light();
    private final JButton bell = new JButton();
    private final JButton grid = new JButton();
    private final JButton messages = new JButton();
    private final JLabel clock = new JLabel();
    private final JButton network = new JButton("TAK Network Status");
    private CoordFormat format;
    private boolean muted;

    private final JLabel credits = new JLabel();

    public StatusBar(CoordFormat initial, Consumer<CoordFormat> onFormat, Runnable onMessages, Runnable onNetwork) {
        super(new BorderLayout());
        Palette p = Theme.palette();
        format = initial;
        setBackground(p.chrome());
        setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 8));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        left.setOpaque(false);
        left.add(new JLabel("tx", tx, JLabel.LEFT));
        left.add(new JLabel("rx", rx, JLabel.LEFT));
        flat(bell);
        bell.setToolTipText("Audible alerts: click to mute or unmute");
        bell.addActionListener(e -> {
            muted = !muted;
            updateBell();
        });
        updateBell();
        left.add(bell);
        grid.setText(format.name());
        grid.setToolTipText("Grid type for positions");
        grid.setFocusable(false);
        grid.addActionListener(e -> {
            JPopupMenu m = new JPopupMenu();
            for (CoordFormat f : CoordFormat.values()) {
                JMenuItem item = new JMenuItem(f.label());
                item.addActionListener(a -> {
                    format = f;
                    grid.setText(f.name());
                    onFormat.accept(f);
                });
                m.add(item);
            }
            m.show(grid, 0, -m.getPreferredSize().height);
        });
        left.add(grid);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 14, 0));
        right.setOpaque(false);
        flat(messages);
        messages.setIcon(Icons.get("feedback", 16, p.alert()));
        messages.setToolTipText("System Messages");
        messages.addActionListener(e -> onMessages.run());
        setMessageCount(0);
        clock.setFont(clock.getFont().deriveFont(Font.PLAIN, 12f));
        flat(network);
        network.setHorizontalTextPosition(JButton.LEFT);
        network.addActionListener(e -> onNetwork.run());
        setNetwork(Network.NONE);
        right.add(messages);
        right.add(clock);
        right.add(network);

        add(left, BorderLayout.WEST);
        add(right, BorderLayout.EAST);
        credits.setFont(credits.getFont().deriveFont(11f));
        credits.setForeground(new java.awt.Color(0x9A9A9A));
        credits.setHorizontalAlignment(JLabel.RIGHT);
        add(credits, BorderLayout.CENTER);

        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT);
        Timer t = new Timer(1000, e -> clock.setText(f.format(ZonedDateTime.now(ZoneOffset.UTC))));
        t.setInitialDelay(0);
        t.start();
    }

    public CoordFormat format() {
        return format;
    }

    public boolean muted() {
        return muted;
    }

    /** Shows the credits for the maps on screen, in full in the tooltip. */
    public void setCredits(String text) {
        credits.setText(text);
        credits.setToolTipText(text == null || text.isEmpty() ? null : text);
    }

    public void setMessageCount(int n) {
        messages.setText(n + " System Messages");
    }

    public void setNetwork(Network state) {
        Palette p = Theme.palette();
        Color c = switch (state) {
            case NONE -> new Color(0x8A8A8A);
            case UP -> p.ok();
            case DOWN -> p.alert();
        };
        network.setIcon(Icons.get(state == Network.UP ? "cloud" : "cloud_off", 18, c));
        network.setToolTipText(switch (state) {
            case NONE -> "No TAK Server set up";
            case UP -> "Connected to a TAK Server";
            case DOWN -> "TAK Server disconnected";
        });
    }

    /** Blinks tx or rx for traffic out or in. */
    public void blink(boolean transmit) {
        (transmit ? tx : rx).blink();
    }

    private void updateBell() {
        bell.setIcon(Icons.get(muted ? "notifications_off" : "notifications_active", 16, Theme.palette().icon()));
    }

    private static void flat(JButton b) {
        b.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
        b.setFocusable(false);
    }

    static String distance(double m) {
        double miles = m / 1609.344;
        if (miles < 0.1) {
            return String.format(Locale.ROOT, "%.0f ft", m * 3.28084);
        }
        return String.format(Locale.ROOT, miles < 10 ? "%.2f mi" : "%.1f mi", miles);
    }

    // Grey light that flashes green.
    private final class Light implements Icon {
        private boolean lit;
        private Timer off;

        void blink() {
            lit = true;
            StatusBar.this.repaint();
            if (off != null) {
                off.stop();
            }
            off = new Timer(250, e -> {
                lit = false;
                StatusBar.this.repaint();
            });
            off.setRepeats(false);
            off.start();
        }

        @Override
        public void paintIcon(Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(lit ? Theme.palette().ok() : new Color(0x6A6A6A));
            g.fillOval(x + 1, y + 1, 11, 11);
            g.setColor(new Color(255, 255, 255, 90));
            g.fillOval(x + 3, y + 2, 5, 4);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 13;
        }

        @Override
        public int getIconHeight() {
            return 13;
        }
    }
}
