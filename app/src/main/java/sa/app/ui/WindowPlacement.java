package sa.app.ui;

import java.awt.Frame;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.Locale;
import javax.swing.JFrame;
import sa.app.Settings;

/** Opens the main window maximized and remembers its size and place. */
public final class WindowPlacement {

    static final String BOUNDS = "ui.window.bounds";
    static final String MAXIMIZED = "ui.window.maximized";
    // Gap around the restored window.
    private static final int MARGIN = 48;

    private WindowPlacement() {
    }

    /** Sizes and places the frame before it is shown, then keeps the saved placement current. */
    public static void apply(JFrame frame, Settings settings) {
        Rectangle work = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        Rectangle restored = parse(settings.get(BOUNDS, ""));
        if (restored == null || !fits(restored)) {
            restored = defaultBounds(work);
        }
        frame.setBounds(restored);
        if (settings.getBool(MAXIMIZED, true)) {
            frame.setExtendedState(Frame.MAXIMIZED_BOTH);
        }
        track(frame, settings);
    }

    /** Default restored size, kept smaller than the screen so GNOME does not treat it as fullscreen. */
    static Rectangle defaultBounds(Rectangle work) {
        int w = Math.min(1600, work.width - 2 * MARGIN);
        int h = Math.min(900, work.height - 2 * MARGIN);
        w = Math.max(w, Math.min(900, work.width));
        h = Math.max(h, Math.min(560, work.height));
        return new Rectangle(work.x + (work.width - w) / 2, work.y + (work.height - h) / 2, w, h);
    }

    // Saves the window bounds and maximized state as they change.
    private static void track(JFrame frame, Settings settings) {
        frame.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentMoved(ComponentEvent e) {
                remember();
            }

            @Override
            public void componentResized(ComponentEvent e) {
                remember();
            }

            private void remember() {
                if (frame.isShowing() && (frame.getExtendedState() & Frame.MAXIMIZED_BOTH) == 0) {
                    settings.set(BOUNDS, format(frame.getBounds()));
                }
            }
        });
        frame.addWindowStateListener(e -> settings.set(MAXIMIZED,
            Boolean.toString((e.getNewState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH)));
    }

    // True when saved bounds fit on a current screen.
    static boolean fits(Rectangle r) {
        for (GraphicsDevice d : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
            Rectangle screen = d.getDefaultConfiguration().getBounds();
            Rectangle seen = screen.intersection(r);
            boolean smaller = r.width < screen.width && r.height < screen.height;
            if (smaller && !seen.isEmpty() && (long) seen.width * seen.height * 2 > (long) r.width * r.height) {
                return true;
            }
        }
        return false;
    }

    static String format(Rectangle r) {
        return String.format(Locale.ROOT, "%d,%d,%d,%d", r.x, r.y, r.width, r.height);
    }

    static Rectangle parse(String s) {
        String[] f = s.split(",");
        if (f.length != 4) {
            return null;
        }
        try {
            Rectangle r = new Rectangle(Integer.parseInt(f[0].trim()), Integer.parseInt(f[1].trim()),
                Integer.parseInt(f[2].trim()), Integer.parseInt(f[3].trim()));
            return r.width > 0 && r.height > 0 ? r : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
