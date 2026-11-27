package sa.app.ui;

import com.formdev.flatlaf.FlatClientProperties;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;
import sa.core.coord.CoordFormat;
import sa.core.geo.Geodesy;
import sa.core.geo.GeoPoint;

/** Bottom bar: notifications, coordinate format, pointer position, connection lights, UTC clock. */
public final class StatusBar extends JPanel {

    private final JButton bell = new JButton();
    private final JButton formatButton = new JButton();
    private final JLabel position = new JLabel(" ");
    private final JLabel range = new JLabel(" ");
    private final JLabel message = new JLabel(" ");
    private final JPanel lights = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
    private final JLabel clock = new JLabel();
    private CoordFormat format;
    private int unread;
    private Timer messageTimer;

    public StatusBar(CoordFormat initial, Consumer<CoordFormat> onFormat, Runnable onBell) {
        super(new BorderLayout());
        Palette p = Theme.palette();
        format = initial;
        setBackground(p.backgroundLighter());
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, p.line()),
            BorderFactory.createEmptyBorder(1, 4, 1, 8)));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        flat(bell);
        bell.setToolTipText("Notifications");
        bell.addActionListener(e -> onBell.run());
        updateBell();
        flat(formatButton);
        formatButton.setToolTipText("Coordinate format: click to change");
        formatButton.addActionListener(e -> {
            format = format.next();
            formatButton.setText(format.name());
            onFormat.accept(format);
        });
        formatButton.setText(format.name());
        formatButton.setFont(formatButton.getFont().deriveFont(Font.BOLD));
        position.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        position.setForeground(p.text());
        range.setForeground(p.textDim());
        left.add(bell);
        left.add(formatButton);
        left.add(position);
        left.add(range);

        message.setHorizontalAlignment(JLabel.CENTER);
        message.setForeground(p.accentBold());

        lights.setOpaque(false);
        clock.setFont(new Font(Font.MONOSPACED, Font.BOLD, 12));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        right.setOpaque(false);
        right.add(lights);
        right.add(clock);

        add(left, BorderLayout.WEST);
        add(message, BorderLayout.CENTER);
        add(right, BorderLayout.EAST);

        DateTimeFormatter f = DateTimeFormatter.ofPattern("HH:mm:ss'Z'", Locale.ROOT);
        Timer t = new Timer(1000, e -> clock.setText(f.format(ZonedDateTime.now(ZoneOffset.UTC))));
        t.setInitialDelay(0);
        t.start();
    }

    public CoordFormat format() {
        return format;
    }

    public void pointer(Optional<GeoPoint> where, Optional<Geodesy.Inverse> fromSelf) {
        position.setText(where.map(format::format).orElse(" "));
        range.setText(fromSelf.map(r -> String.format(Locale.ROOT, "%s  %.0f°T", distance(r.distanceMetres()),
            r.initialBearing())).orElse(""));
    }

    /** Shows a message in the middle for a few seconds. */
    public void flash(String text) {
        message.setText(text);
        if (messageTimer != null) {
            messageTimer.stop();
        }
        messageTimer = new Timer(6000, e -> message.setText(" "));
        messageTimer.setRepeats(false);
        messageTimer.start();
    }

    public void notifyCount(int n) {
        unread = n;
        updateBell();
    }

    /** Replaces the lights: one per connection, green when up. */
    public void setLights(java.util.List<Light> list) {
        lights.removeAll();
        for (Light l : list) {
            JLabel label = new JLabel(l.name(), new Dot(l.up() ? Theme.palette().ok() : Theme.palette().alert()),
                JLabel.LEFT);
            label.setToolTipText(l.detail());
            lights.add(label);
        }
        lights.revalidate();
        lights.repaint();
    }

    public record Light(String name, boolean up, String detail) {
    }

    private void updateBell() {
        bell.setIcon(Icons.get("notifications", 16, unread > 0 ? Theme.palette().accentBold() : Theme.palette().icon()));
        bell.setText(unread > 0 ? Integer.toString(unread) : "");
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

    private record Dot(Color color) implements Icon {
        @Override
        public void paintIcon(java.awt.Component c, Graphics g0, int x, int y) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(color);
            g.fillOval(x + 1, y + 1, 9, 9);
            g.dispose();
        }

        @Override
        public int getIconWidth() {
            return 11;
        }

        @Override
        public int getIconHeight() {
            return 11;
        }
    }
}
