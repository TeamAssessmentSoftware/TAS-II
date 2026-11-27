package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.util.List;
import sa.app.ui.Icons;

/**
 * The ring of actions TAKX opens when an item on the globe is clicked. Drawn by the globe pane,
 * so it composes over the map like any other overlay.
 */
final class RadialMenu {

    /** One wedge: what it does, its icon and its name; disabled wedges are shown greyed. */
    record Action(String id, String icon, String label, boolean enabled) {
    }

    // order clockwise from the top, as TAKX lays them out
    static final List<Action> ITEM_ACTIONS = List.of(
        new Action("send", "share", "Send as CoT", true),
        new Action("keepinview", "visibility_lock", "Keep in View", true),
        new Action("centeron", "my_location", "Center On", true),
        new Action("goto", "public", "Go To", true),
        new Action("undo", "undo", "Undo", false),
        new Action("devicelog", "description", "Device Log", false),
        new Action("configure", "settings", "Configure", false),
        new Action("open", "folder_open", "Open", true),
        new Action("fineadjust", "open_with", "Fine Adjust", false),
        new Action("measureto", "straighten", "Measure To", true),
        new Action("clearalarms", "alarm_off", "Clear Alarms", false),
        new Action("hide", "visibility_off", "Hide", true),
        new Action("delete", "delete", "Delete", true),
        new Action("deactivate", "cancel", "Deactivate", false));

    static final int INNER = 58;
    static final int OUTER = 118;

    private final List<Action> actions;
    private final double cx;
    private final double cy;
    private int hover = -1;

    RadialMenu(List<Action> actions, double cx, double cy) {
        this.actions = actions;
        this.cx = cx;
        this.cy = cy;
    }

    double cx() {
        return cx;
    }

    double cy() {
        return cy;
    }

    /** The action under a point, or null for the hole or outside. */
    Action at(double x, double y) {
        int i = indexAt(x, y);
        return i < 0 ? null : actions.get(i);
    }

    boolean contains(double x, double y) {
        double r = Math.hypot(x - cx, y - cy);
        return r <= OUTER;
    }

    void hover(double x, double y) {
        hover = indexAt(x, y);
    }

    private int indexAt(double x, double y) {
        double r = Math.hypot(x - cx, y - cy);
        if (r < INNER || r > OUTER) {
            return -1;
        }
        // angle clockwise from straight up
        double a = Math.toDegrees(Math.atan2(x - cx, -(y - cy)));
        double step = 360.0 / actions.size();
        a = (a + step / 2 + 360) % 360;
        return (int) (a / step);
    }

    void paint(Graphics2D g, java.awt.Component c) {
        double step = 360.0 / actions.size();
        for (int i = 0; i < actions.size(); i++) {
            Action act = actions.get(i);
            // Arc2D counts degrees counter-clockwise from 3 o'clock; wedge i is centred i steps clockwise of 12
            double start = 90 + step / 2 - i * step;
            Area wedge = new Area(new Arc2D.Double(cx - OUTER, cy - OUTER, 2 * OUTER, 2 * OUTER, start, -step, Arc2D.PIE));
            wedge.subtract(new Area(new Ellipse2D.Double(cx - INNER, cy - INNER, 2 * INNER, 2 * INNER)));
            g.setColor(i == hover && act.enabled() ? new Color(0x1E3A5F) : new Color(16, 28, 48, 235));
            g.fill(wedge);
            g.setColor(new Color(255, 255, 255, 40));
            g.setStroke(new BasicStroke(1.5f));
            g.draw(wedge);
            double mid = Math.toRadians(i * step);
            double r = (INNER + OUTER) / 2.0;
            int ix = (int) (cx + Math.sin(mid) * r) - 13;
            int iy = (int) (cy - Math.cos(mid) * r) - 13;
            Color fg = act.enabled() ? Color.WHITE : new Color(255, 255, 255, 70);
            Icons.get(act.icon(), 26, fg).paintIcon(c, g, ix, iy);
        }
        if (hover >= 0) {
            Action act = actions.get(hover);
            String text = act.label() + (act.enabled() ? "" : " (not available yet)");
            g.setFont(g.getFont().deriveFont(java.awt.Font.BOLD, 12f));
            int w = g.getFontMetrics().stringWidth(text);
            g.setColor(new Color(0, 0, 0, 190));
            g.fillRoundRect((int) cx - w / 2 - 6, (int) (cy + OUTER + 6), w + 12, 20, 6, 6);
            g.setColor(Color.WHITE);
            g.drawString(text, (int) cx - w / 2, (int) (cy + OUTER + 21));
        }
    }
}
