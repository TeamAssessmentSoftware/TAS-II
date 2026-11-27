package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import sa.core.cot.Affiliation;

/**
 * MIL-STD-2525 affiliation frames for ground units, drawn with Java2D at any size:
 * friend rectangle (cyan), hostile diamond (red), neutral square (green), unknown quatrefoil (yellow).
 */
public final class Symbols {

    public static final Color FRIEND = new Color(128, 224, 255);
    public static final Color HOSTILE = new Color(255, 128, 128);
    public static final Color NEUTRAL = new Color(170, 255, 170);
    public static final Color UNKNOWN = new Color(255, 255, 128);

    private Symbols() {
    }

    public static Color fill(Affiliation a) {
        return switch (a.frame()) {
            case FRIEND -> FRIEND;
            case HOSTILE -> HOSTILE;
            case NEUTRAL -> NEUTRAL;
            default -> UNKNOWN;
        };
    }

    /** Draws a frame centred on (cx, cy); size is the frame's height in pixels. */
    public static void frame(Graphics2D g, Affiliation a, double cx, double cy, double size) {
        java.awt.Shape s = shape(a.frame(), cx, cy, size);
        g.setColor(fill(a));
        g.fill(s);
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke((float) Math.max(1.2, size / 14)));
        g.draw(s);
    }

    static java.awt.Shape shape(Affiliation frame, double cx, double cy, double size) {
        double h = size;
        return switch (frame) {
            case FRIEND -> new Rectangle2D.Double(cx - h * 0.75, cy - h / 2, h * 1.5, h);
            case HOSTILE -> {
                Path2D.Double p = new Path2D.Double();
                double r = h * 0.71;
                p.moveTo(cx, cy - r);
                p.lineTo(cx + r, cy);
                p.lineTo(cx, cy + r);
                p.lineTo(cx - r, cy);
                p.closePath();
                yield p;
            }
            case NEUTRAL -> new Rectangle2D.Double(cx - h / 2, cy - h / 2, h, h);
            default -> {
                // four overlapping circles make the unknown quatrefoil
                double r = h * 0.3;
                java.awt.geom.Area area = new java.awt.geom.Area();
                area.add(new java.awt.geom.Area(new Ellipse2D.Double(cx - r, cy - h / 2 - r * 0.2, 2 * r, 2 * r)));
                area.add(new java.awt.geom.Area(new Ellipse2D.Double(cx - r, cy + h / 2 - 1.8 * r, 2 * r, 2 * r)));
                area.add(new java.awt.geom.Area(new Ellipse2D.Double(cx - h / 2 - r * 0.2, cy - r, 2 * r, 2 * r)));
                area.add(new java.awt.geom.Area(new Ellipse2D.Double(cx + h / 2 - 1.8 * r, cy - r, 2 * r, 2 * r)));
                area.add(new java.awt.geom.Area(new Rectangle2D.Double(cx - r, cy - r, 2 * r, 2 * r)));
                yield area;
            }
        };
    }
}
