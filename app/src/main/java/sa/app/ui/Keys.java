package sa.app.ui;

import java.awt.BasicStroke;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import javax.swing.AbstractAction;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.LayoutFocusTraversalPolicy;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.plaf.InputMapUIResource;

/** Keyboard access for controls that only took the mouse. */
public final class Keys {

    private Keys() {
    }

    /** Lets Enter press a focused button, as Space does. */
    static void enterPressesButtons() {
        for (String key : new String[] {"Button.focusInputMap", "ToggleButton.focusInputMap"}) {
            InputMap map = new InputMapUIResource();
            for (String stroke : new String[] {"SPACE", "ENTER"}) {
                map.put(KeyStroke.getKeyStroke(stroke), "pressed");
                map.put(KeyStroke.getKeyStroke("released " + stroke), "released");
            }
            UIManager.put(key, map);
        }
    }

    /** Lets Tab reach a control while clicks leave the focus where it is. */
    public static void tabOnly(JComponent c) {
        c.setFocusable(true);
        c.setRequestFocusEnabled(false);
        c.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                c.scrollRectToVisible(new java.awt.Rectangle(c.getSize()));
            }
        });
    }

    /** Makes a label work as a button from the keyboard. */
    public static void clickable(JComponent c, Runnable action) {
        tabOnly(c);
        c.setBorder(new Ring(c.getBorder()));
        c.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                c.repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                c.repaint();
            }
        });
        bind(c, "ENTER", action);
        bind(c, "SPACE", action);
    }

    /** Runs an action for a key while the component has the focus. */
    public static void bind(JComponent c, String stroke, Runnable action) {
        bind(c, JComponent.WHEN_FOCUSED, stroke, action);
    }

    /** Runs an action for a key while the component or anything in it has the focus. */
    public static void bindInside(JComponent c, String stroke, Runnable action) {
        bind(c, JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, stroke, action);
    }

    private static void bind(JComponent c, int when, String stroke, Runnable action) {
        String name = "keys-" + when + "-" + stroke;
        c.getInputMap(when).put(KeyStroke.getKeyStroke(stroke), name);
        c.getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    /** Moves the focus to the first control inside a container that takes it. */
    public static boolean focusFirst(Container in) {
        if (!in.isShowing()) {
            return false;
        }
        Component first = new LayoutFocusTraversalPolicy().getFirstComponent(in);
        return first != null && first.requestFocusInWindow();
    }

    // Border that outlines its component while that has the focus.
    private record Ring(Border inner) implements Border {
        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            if (inner != null) {
                inner.paintBorder(c, g, x, y, w, h);
            }
            if (c.isFocusOwner()) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setColor(Theme.palette().accentBold());
                g2.setStroke(new BasicStroke(2f));
                g2.drawRect(x + 1, y + 1, w - 2, h - 2);
                g2.dispose();
            }
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return inner == null ? new Insets(0, 0, 0, 0) : inner.getBorderInsets(c);
        }

        @Override
        public boolean isBorderOpaque() {
            return false;
        }
    }
}
