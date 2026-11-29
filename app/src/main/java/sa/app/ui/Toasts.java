package sa.app.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JTextArea;
import javax.swing.Timer;

/** Short popups stacked at the bottom right of the window, as TAKX shows its notifications. */
public final class Toasts {

    private static final int WIDTH = 380;
    private static final int GAP = 8;
    private static final int MAX = 4;

    private final JRootPane root;
    private final List<JComponent> showing = new ArrayList<>();

    public Toasts(JRootPane root) {
        this.root = root;
        root.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                layout();
            }
        });
    }

    /** Shows a message with a colored icon for some milliseconds. */
    public void show(String text, String icon, Color color, int millis) {
        JPanel card = new JPanel(new BorderLayout(10, 0));
        card.setBackground(Theme.palette().chrome());
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(color, 1),
            BorderFactory.createEmptyBorder(10, 10, 10, 6)));
        JLabel mark = new JLabel(Icons.get(icon, 20, color));
        mark.setVerticalAlignment(JLabel.TOP);
        JTextArea body = new JTextArea(text);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setEditable(false);
        body.setOpaque(false);
        body.setFont(body.getFont().deriveFont(body.getFont().getSize2D() + 1f));
        body.setForeground(Theme.palette().text());
        JButton close = new JButton(Icons.get("close", 14));
        close.putClientProperty(com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE,
            com.formdev.flatlaf.FlatClientProperties.BUTTON_TYPE_BORDERLESS);
        close.setVerticalAlignment(JButton.TOP);
        card.add(mark, BorderLayout.WEST);
        card.add(body, BorderLayout.CENTER);
        card.add(close, BorderLayout.EAST);
        body.setSize(WIDTH - 70, Short.MAX_VALUE);
        int h = Math.max(44, body.getPreferredSize().height + 22);
        card.setSize(new Dimension(WIDTH, h));

        Timer timer = new Timer(Math.max(1000, millis), e -> remove(card));
        timer.setRepeats(false);
        close.addActionListener(e -> {
            timer.stop();
            remove(card);
        });
        showing.add(0, card);
        while (showing.size() > MAX) {
            remove(showing.get(showing.size() - 1));
        }
        root.getLayeredPane().add(card, JLayeredPane.POPUP_LAYER);
        layout();
        timer.start();
    }

    private void remove(JComponent card) {
        if (showing.remove(card)) {
            root.getLayeredPane().remove(card);
            layout();
        }
    }

    // Stacks the popups upward from just above the status bar.
    private void layout() {
        int y = root.getHeight() - 40;
        for (JComponent c : showing) {
            y -= c.getHeight();
            c.setLocation(root.getWidth() - WIDTH - 16, y);
            y -= GAP;
        }
        root.getLayeredPane().revalidate();
        root.getLayeredPane().repaint();
    }
}
