package sa.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import org.junit.jupiter.api.Test;

class TwoFingersTest {

    private static Point2D.Double p(double x, double y) {
        return new Point2D.Double(x, y);
    }

    // Moves both fingers in even steps and returns the total scale, turn and tilt.
    private static double[] run(Point2D.Double a0, Point2D.Double b0, Point2D.Double a1, Point2D.Double b1) {
        TwoFingers f = new TwoFingers(a0, b0);
        double[] sum = {1, 0, 0};
        for (int i = 1; i <= 20; i++) {
            double t = i / 20.0;
            TwoFingers.Step s = f.move(p(a0.x + (a1.x - a0.x) * t, a0.y + (a1.y - a0.y) * t),
                p(b0.x + (b1.x - b0.x) * t, b0.y + (b1.y - b0.y) * t));
            if (s != null) {
                sum[0] *= s.scale();
                sum[1] += s.turn();
                sum[2] += s.tilt();
            }
        }
        return sum;
    }

    @Test
    void spreadingZoomsIn() {
        double[] s = run(p(350, 300), p(450, 300), p(200, 300), p(600, 300));
        assertTrue(s[0] > 2.5);
        assertEquals(0, s[1], 0.01);
        assertEquals(0, s[2], 0.01);
    }

    @Test
    void twistingTurnsClockwise() {
        double[] s = run(p(300, 300), p(500, 300), p(330, 230), p(470, 370));
        assertTrue(s[1] > 20);
    }

    @Test
    void draggingBothUpTilts() {
        double[] s = run(p(300, 450), p(500, 450), p(300, 300), p(500, 300));
        assertTrue(s[2] > 100);
        assertEquals(1, s[0], 0.001);
    }
}
