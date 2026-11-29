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
                assertThat(h.matrix()[i]).as(name + " entry " + i).isCloseTo(want[i], within(1e-9 * (1 + Math.abs(want[i]))));
                assertThat(back.matrix()[i]).as(name + " inverse entry " + i)
                    .isCloseTo(wantBack[i], within(1e-9 * (1 + Math.abs(wantBack[i]))));
            }
            for (JsonElement p : c.getAsJsonArray("points")) {
                double[] q = doubles(p.getAsJsonArray());
                double[] to = h.map(q[0], q[1]);
                assertThat(to[0]).as(name + " " + p).isCloseTo(q[2], within(1e-6));
                assertThat(to[1]).as(name + " " + p).isCloseTo(q[3], within(1e-6));
                double[] from = back.map(to[0], to[1]);
                assertThat(from[0]).as(name + " back " + p).isCloseTo(q[4], within(1e-6));
                assertThat(from[1]).as(name + " back " + p).isCloseTo(q[5], within(1e-6));
                assertThat(h.scale(q[0], q[1])).as(name + " " + p).isPositive();
            }
        }
    }

    @Test
    void threePointsInALineAreRefused() {
        assertThatThrownBy(() -> Homography.fromQuads(new double[] {0, 0, 1, 1, 2, 2, 0, 5},
            new double[] {0, 0, 1, 0, 1, 1, 0, 1})).isInstanceOf(IllegalArgumentException.class);
    }
}
