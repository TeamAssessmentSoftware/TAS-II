package sa.core.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

/** Checks projective transforms against OpenCV's getPerspectiveTransform and perspectiveTransform. */
class HomographyTest {

    private static double[] doubles(JsonArray a) {
        double[] out = new double[a.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = a.get(i).getAsDouble();
        }
        return out;
    }

    // OpenCV's own solve is good to a few parts in a billion on the meter-sized case, so checks allow 1e-8 of the size.
    private static org.assertj.core.data.Offset<Double> near(double v) {
        return within(1e-8 * Math.max(1, Math.abs(v)));
    }

    @Test
    void matchesOpenCv() {
        JsonArray cases = Vectors.load("homography.json").getAsJsonArray("cases");
        assertThat(cases.size()).isEqualTo(5);
        for (JsonElement el : cases) {
            JsonObject c = el.getAsJsonObject();
            String name = c.get("name").getAsString();
            Homography h = Homography.fromQuads(doubles(c.getAsJsonArray("src")), doubles(c.getAsJsonArray("dst")));
            Homography back = h.inverse();
            double[] want = doubles(c.getAsJsonArray("matrix"));
            double[] wantBack = doubles(c.getAsJsonArray("inverse"));
            for (int i = 0; i < 9; i++) {
                assertThat(h.matrix()[i]).as(name + " entry " + i).isCloseTo(want[i], near(want[i]));
                assertThat(back.matrix()[i]).as(name + " inverse entry " + i).isCloseTo(wantBack[i], near(wantBack[i]));
            }
            for (JsonElement p : c.getAsJsonArray("points")) {
                double[] q = doubles(p.getAsJsonArray());
                double[] to = h.map(q[0], q[1]);
                assertThat(to[0]).as(name + " " + p).isCloseTo(q[2], near(q[2]));
                assertThat(to[1]).as(name + " " + p).isCloseTo(q[3], near(q[3]));
                double[] from = back.map(to[0], to[1]);
                assertThat(from[0]).as(name + " back " + p).isCloseTo(q[4], near(q[4]));
                assertThat(from[1]).as(name + " back " + p).isCloseTo(q[5], near(q[5]));
                assertThat(h.scale(q[0], q[1])).as(name + " " + p).isPositive();
            }
        }
    }

    @Test
    void stretchMatchesSmallSteps() {
        for (JsonElement el : Vectors.load("homography.json").getAsJsonArray("cases")) {
            JsonObject c = el.getAsJsonObject();
            double[] src = doubles(c.getAsJsonArray("src"));
            Homography h = Homography.fromQuads(src, doubles(c.getAsJsonArray("dst")));
            double d = 1e-5 * Math.max(Math.abs(src[4] - src[0]), Math.abs(src[5] - src[1]));
            for (JsonElement p : c.getAsJsonArray("points")) {
                double[] q = doubles(p.getAsJsonArray());
                double[] east = h.map(q[0] + d, q[1]);
                double[] west = h.map(q[0] - d, q[1]);
                double[] north = h.map(q[0], q[1] + d);
                double[] south = h.map(q[0], q[1] - d);
                double alongX = Math.hypot(east[0] - west[0], east[1] - west[1]) / (2 * d);
                double alongY = Math.hypot(north[0] - south[0], north[1] - south[1]) / (2 * d);
                double want = Math.max(alongX, alongY);
                assertThat(h.stretch(q[0], q[1])).as(c.get("name").getAsString() + " " + p)
                    .isCloseTo(want, within(1e-5 * want));
            }
        }
    }

    @Test
    void threePointsInALineAreRefused() {
        assertThatThrownBy(() -> Homography.fromQuads(new double[] {0, 0, 1, 1, 2, 2, 0, 5},
            new double[] {0, 0, 1, 0, 1, 1, 0, 1})).isInstanceOf(IllegalArgumentException.class);
    }
}
