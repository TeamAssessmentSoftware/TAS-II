package sa.app.ui;

import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.EventQueue;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import sa.engine.gl.XTouch;

/** Touch screen input that Java itself reports only as a mouse. */
public final class Touch {

    private static final int SLOP = 8;

    /** A component that follows two fingers. */
    public interface Pinchable {
        void pinchStarted();

        void pinched(TwoFingers.Step step);
    }

    private static final Map<Integer, Point2D.Double> FINGERS = new LinkedHashMap<>();
    private static Component target;
    private static TwoFingers gesture;
    private static boolean several;

    private Touch() {
    }

    /** Starts reading touches, and must run on the event thread. */
    public static void install() {
        Toolkit.getDefaultToolkit().getSystemEventQueue().push(new DragScroll());
        XTouch.start((id, phase, x, y) -> SwingUtilities.invokeLater(() -> touched(id, phase, x, y)));
    }

    /** Returns whether the current touch has used more than one finger. */
    public static boolean several() {
        return several;
    }

    private static void touched(int id, XTouch.Phase phase, double x, double y) {
        if (phase == XTouch.Phase.END) {
            FINGERS.remove(id);
            gesture = null;
            if (FINGERS.isEmpty()) {
                several = false;
                target = null;
            }
            return;
        }
        FINGERS.put(id, new Point2D.Double(x, y));
        if (FINGERS.size() != 2) {
            gesture = null;
            return;
        }
        Iterator<Point2D.Double> it = FINGERS.values().iterator();
        Point2D.Double a = it.next();
        Point2D.Double b = it.next();
        if (gesture == null) {
            several = true;
            target = pinchableAt(a, b);
            if (target != null) {
                gesture = new TwoFingers(local(a), local(b));
                ((Pinchable) target).pinchStarted();
            }
            return;
        }
        TwoFingers.Step step = gesture.move(local(a), local(b));
        if (step != null) {
            ((Pinchable) target).pinched(step);
        }
    }

    private static Component pinchableAt(Point2D.Double a, Point2D.Double b) {
        for (Window w : Window.getWindows()) {
            if (!w.isShowing() || !(w.isActive() || w.isFocused())) {
                continue;
            }
            Point2D.Double p = scaled(w, new Point2D.Double((a.x + b.x) / 2, (a.y + b.y) / 2));
            Point at = w.getLocationOnScreen();
            Component c = SwingUtilities.getDeepestComponentAt(w, (int) p.x - at.x, (int) p.y - at.y);
            while (c != null && !(c instanceof Pinchable)) {
                c = c.getParent();
            }
            if (c != null) {
                return c;
            }
        }
        return null;
    }

    // Screen pixels to points inside the component being pinched.
    private static Point2D.Double local(Point2D.Double p) {
        Point2D.Double s = scaled(target, p);
        Point at = target.isShowing() ? target.getLocationOnScreen() : new Point();
        return new Point2D.Double(s.x - at.x, s.y - at.y);
    }

    private static Point2D.Double scaled(Component c, Point2D.Double p) {
        AffineTransform t = c.getGraphicsConfiguration().getDefaultTransform();
        return new Point2D.Double(p.x / t.getScaleX(), p.y / t.getScaleY());
    }

    // Scrolls lists and panels when a finger drags them.
    private static final class DragScroll extends EventQueue {
        private Component pressed;
        private Point last;
        private Point start;
        private JScrollPane pane;

        @Override
        protected void dispatchEvent(AWTEvent e) {
            if (e instanceof MouseEvent m && m.getSource() instanceof Window w) {
                if (m.getID() == MouseEvent.MOUSE_PRESSED) {
                    pressed = SwingUtilities.getDeepestComponentAt(w, m.getX(), m.getY());
                    start = m.getPoint();
                    last = start;
                    pane = null;
                } else if (m.getID() == MouseEvent.MOUSE_DRAGGED && !FINGERS.isEmpty() && scrolled(m)) {
                    return;
                } else if (m.getID() == MouseEvent.MOUSE_RELEASED && pane != null) {
                    pane = null;
                    pressed = null;
                    // Released off the window so the control under the finger is not pressed.
                    m.translatePoint(-100_000, -100_000);
                }
            }
            super.dispatchEvent(e);
        }

        private boolean scrolled(MouseEvent m) {
            if (pane == null) {
                if (pressed == null || start.distance(m.getPoint()) <= SLOP) {
                    return false;
                }
                pane = scrollable(pressed, Math.abs(m.getX() - start.x) > Math.abs(m.getY() - start.y));
                if (pane == null) {
                    pressed = null;
                    return false;
                }
            }
            JViewport v = pane.getViewport();
            Point at = v.getViewPosition();
            int maxX = Math.max(0, v.getView().getWidth() - v.getWidth());
            int maxY = Math.max(0, v.getView().getHeight() - v.getHeight());
            v.setViewPosition(new Point(Math.clamp(at.x + last.x - m.getX(), 0, maxX),
                Math.clamp(at.y + last.y - m.getY(), 0, maxY)));
            last = m.getPoint();
            return true;
        }

        private static JScrollPane scrollable(Component from, boolean sideways) {
            for (Component c = from; c != null; c = c.getParent()) {
                if (c instanceof JScrollBar || c instanceof JSlider || c instanceof Pinchable) {
                    return null;
                }
                if (c instanceof JScrollPane s && s.getViewport().getView() != null) {
                    JViewport v = s.getViewport();
                    if (sideways ? v.getView().getWidth() > v.getWidth() : v.getView().getHeight() > v.getHeight()) {
                        return s;
                    }
                }
            }
            return null;
        }
    }
}
