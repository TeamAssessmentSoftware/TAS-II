package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.util.List;
import sa.app.ui.Icons;

/** Ring menu of actions for a clicked item. */
final class RadialMenu {

    /** One wedge of the menu. */
    record Action(String id, String icon, String label, boolean enabled) {
    }

    private static final Action DELETE = new Action("delete", "delete", "Delete", true);
    private static final Action SEND = new Action("send", "share", "Send as CoT", true);
    private static final Action KEEP = new Action("keepinview", "visibility", "Keep In View", true);
    private static final Action CENTER = new Action("centeron", "my_location", "Center On", true);
    private static final Action CONFIGURE = new Action("configure", "settings", "Configure", true);
    private static final Action OPEN = new Action("open", "folder_open", "Open", true);
    private static final Action DRIFTER = new Action("drifter", "sailing", "Drifter", true);
    private static final Action BREADCRUMBS = new Action("breadcrumbs", "conversion_path", "Breadcrumbs", true);
    private static final Action GEOFENCE = new Action("geofence", "fence", "GeoFence", false);
    private static final Action FINE = new Action("fineadjust", "open_with", "Fine Adjust", true);
    private static final Action MEASURE = new Action("measureto", "straighten", "Measure To", true);
    private static final Action EDITABLE = new Action("editable", "edit", "Editable", true);
    private static final Action ORIENTABLE = new Action("orientable", "rotate_right", "Orientable", true);
    private static final Action HIDE = new Action("hide", "visibility_off", "Hide", true);
    private static final Action UNDO = new Action("undo", "undo", "Undo Last Move", true);
    private static final Action DEVICE_LOG = new Action("devicelog", "description", "Device Log", true);
    private static final Action CLEAR_ALARMS = new Action("clearalarms", "alarm_off", "Clear Alarms", true);
    private static final Action DEACTIVATE = new Action("deactivate", "cancel", "Deactivate", true);

    /** Wedges for an item clockwise from the top, in TAKX's order for points, shapes and contacts. */
    static List<Action> forItem(boolean shape, boolean closed, boolean contact, boolean canUndo, boolean alarms) {
        List<Action> out = new java.util.ArrayList<>(List.of(DELETE, SEND, KEEP, CENTER));
        if (contact) {
            out.addAll(List.of(OPEN, BREADCRUMBS, DEVICE_LOG, MEASURE, DEACTIVATE));
        } else if (shape) {
            out.addAll(List.of(CONFIGURE, OPEN));
            if (closed) {
                out.add(GEOFENCE);
            }
            out.addAll(List.of(FINE, MEASURE, EDITABLE, ORIENTABLE));
        } else {
            out.addAll(List.of(CONFIGURE, OPEN, DRIFTER, BREADCRUMBS, FINE, MEASURE));
        }
        if (canUndo) {
            out.add(UNDO);
        }
        if (alarms) {
            out.add(CLEAR_ALARMS);
        }
        out.add(HIDE);
        return List.copyOf(out);
    }

    static final int INNER = 58;
    static final int OUTER = 118;

    // Right-click menu on empty map, turned half a wedge.
    static final List<Action> MAP_ACTIONS = List.of(
        new Action("drop-hostile", "frame:HOSTILE", "Hostile", true),
        new Action("drop-friend", "frame:FRIEND", "Friendly", true),
        new Action("copylocation", "", "Copy Location", true),
        new Action("drop-unknown", "frame:UNKNOWN", "Unknown", true),
        new Action("drop-neutral", "frame:NEUTRAL", "Neutral", true));

    private final List<Action> actions;
    private final double cx;
    private final double cy;
    private final double turn;
    private int hover = -1;

    RadialMenu(List<Action> actions, double cx, double cy) {
        this(actions, cx, cy, 0);
    }

    /** Builds a menu turned clockwise by the given degrees. */
    RadialMenu(List<Action> actions, double cx, double cy, double turnDegrees) {
        this.actions = actions;
        this.cx = cx;
        this.cy = cy;
        this.turn = turnDegrees;
    }

    double cx() {
        return cx;
    }

    double cy() {
        return cy;
    }

    /** Returns the action under a point, or null. */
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

    /** Moves the highlight to the next wedge clockwise, or back for a negative step. */
    void step(int by) {
        hover = hover < 0 ? 0 : Math.floorMod(hover + by, actions.size());
    }

    /** Returns the highlighted action, or null. */
    Action highlighted() {
        return hover < 0 ? null : actions.get(hover);
    }

    private int indexAt(double x, double y) {
        double r = Math.hypot(x - cx, y - cy);
        if (r < INNER || r > OUTER) {
            return -1;
        }
        // Angle clockwise from straight up.
        double a = Math.toDegrees(Math.atan2(x - cx, -(y - cy))) - turn;
        double step = 360.0 / actions.size();
        a = (a + step / 2 + 360) % 360;
        return (int) (a / step);
    }

    void paint(Graphics2D g, java.awt.Component c) {
        double step = 360.0 / actions.size();
        for (int i = 0; i < actions.size(); i++) {
            Action act = actions.get(i);
            // Arc2D angles run counter-clockwise from 3 o'clock.
            double start = 90 + step / 2 - i * step - turn;
            Area wedge = new Area(new Arc2D.Double(cx - OUTER, cy - OUTER, 2 * OUTER, 2 * OUTER, start, -step, Arc2D.PIE));
            wedge.subtract(new Area(new Ellipse2D.Double(cx - INNER, cy - INNER, 2 * INNER, 2 * INNER)));
            // Black wedges, dark gray under the pointer.
            g.setColor(i == hover && act.enabled() ? new Color(48, 48, 48, 235) : new Color(0, 0, 0, 235));
            g.fill(wedge);
            g.setColor(new Color(255, 255, 255, 40));
            g.setStroke(new BasicStroke(1.5f));
            g.draw(wedge);
            double mid = Math.toRadians(i * step + turn);
            double r = (INNER + OUTER) / 2.0;
            double mx = cx + Math.sin(mid) * r;
            double my = cy - Math.cos(mid) * r;
            Color fg = act.enabled() ? Color.WHITE : new Color(255, 255, 255, 70);
            if (act.icon().startsWith("frame:")) {
                Symbols.frame(g, sa.core.cot.Affiliation.valueOf(act.icon().substring(6)), mx, my, 20);
            } else if (act.icon().isEmpty()) {
                // Wedges without an icon show their name.
                g.setFont(g.getFont().deriveFont(java.awt.Font.PLAIN, sa.app.ui.Theme.size(11f)));
                int w = g.getFontMetrics().stringWidth(act.label());
                g.setColor(fg);
                g.drawString(act.label(), (int) (mx - w / 2.0), (int) (my + 4));
            } else {
                Icons.get(act.icon(), 26, fg).paintIcon(c, g, (int) mx - 13, (int) my - 13);
            }
        }
        if (hover >= 0) {
            Action act = actions.get(hover);
            String text = act.label() + (act.enabled() ? "" : " (not available yet)");
            g.setFont(g.getFont().deriveFont(java.awt.Font.BOLD, sa.app.ui.Theme.size(12f)));
            int w = g.getFontMetrics().stringWidth(text);
            g.setColor(new Color(0, 0, 0, 190));
            g.fillRoundRect((int) cx - w / 2 - 6, (int) (cy + OUTER + 6), w + 12, 20, 6, 6);
            g.setColor(Color.WHITE);
            g.drawString(text, (int) cx - w / 2, (int) (cy + OUTER + 21));
        }
    }
}
