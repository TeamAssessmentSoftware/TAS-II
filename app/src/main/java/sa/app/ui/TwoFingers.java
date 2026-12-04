package sa.app.ui;

import java.awt.geom.Point2D;

/** Turns two moving fingers into zoom, turn, pan and tilt. */
public final class TwoFingers {

    private static final double SPREAD_LOCK = 0.08;
    private static final double TURN_LOCK = 8;
    private static final double MOVE_LOCK = 12;

    /** One movement, where scale above 1 spreads the fingers and turn is clockwise degrees. */
    public record Step(Point2D.Double from, Point2D.Double to, double scale, double turn, double tilt) {
    }

    private final Point2D.Double startA;
    private final Point2D.Double startB;
    private Point2D.Double a;
    private Point2D.Double b;
    private boolean locked;
    private boolean tilting;
    private boolean turning;

    public TwoFingers(Point2D.Double a, Point2D.Double b) {
        this.startA = a;
        this.startB = b;
        this.a = a;
        this.b = b;
    }

    /** Returns the movement since the last call, or null until the fingers show what they are doing. */
    public Step move(Point2D.Double na, Point2D.Double nb) {
        double twist = wrap(angle(na, nb) - angle(startA, startB));
        if (!locked) {
            double spread = Math.abs(Math.log(gap(na, nb) / gap(startA, startB)));
            double ya = na.y - startA.y;
            double yb = nb.y - startB.y;
            boolean together = ya * yb > 0 && Math.min(Math.abs(ya), Math.abs(yb)) > MOVE_LOCK
                && Math.abs(ya) > 1.5 * Math.abs(na.x - startA.x) && Math.abs(yb) > 1.5 * Math.abs(nb.x - startB.x);
            tilting = together && spread < SPREAD_LOCK;
            turning = Math.abs(twist) >= TURN_LOCK;
            locked = tilting || turning || spread >= SPREAD_LOCK
                || middle(na, nb).distance(middle(startA, startB)) > 2 * MOVE_LOCK;
            if (locked) {
                a = na;
                b = nb;
            }
            return null;
        }
        double turn = 0;
        if (turning) {
            turn = wrap(angle(na, nb) - angle(a, b));
        } else if (!tilting && Math.abs(twist) >= 2 * TURN_LOCK) {
            turning = true;
        }
        Point2D.Double from = middle(a, b);
        Point2D.Double to = middle(na, nb);
        Step s = tilting ? new Step(from, from, 1, 0, from.y - to.y)
            : new Step(from, to, gap(na, nb) / gap(a, b), turn, 0);
        a = na;
        b = nb;
        return s;
    }

    private static Point2D.Double middle(Point2D.Double p, Point2D.Double q) {
        return new Point2D.Double((p.x + q.x) / 2, (p.y + q.y) / 2);
    }

    private static double gap(Point2D.Double p, Point2D.Double q) {
        return Math.max(1, p.distance(q));
    }

    private static double angle(Point2D.Double p, Point2D.Double q) {
        return Math.toDegrees(Math.atan2(q.y - p.y, q.x - p.x));
    }

    private static double wrap(double deg) {
        return Math.IEEEremainder(deg, 360);
    }
}
