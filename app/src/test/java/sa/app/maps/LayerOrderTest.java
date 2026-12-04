package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LayerOrderTest {

    @Test
    void moveKeepsEveryKeyAndPutsTheKeyNextToTheTarget() {
        Random r = new Random(20261201);
        for (int n = 2; n < 12; n++) {
            List<String> order = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                order.add("k" + i);
            }
            for (int t = 0; t < 50; t++) {
                String key = order.get(r.nextInt(n));
                String target = order.get(r.nextInt(n));
                boolean after = r.nextBoolean();
                List<String> moved = LayerOrder.move(order, key, target, after);
                assertThat(moved).containsExactlyInAnyOrderElementsOf(order);
                if (!key.equals(target)) {
                    assertThat(moved.indexOf(key) - moved.indexOf(target)).isEqualTo(after ? 1 : -1);
                }
                order = moved;
            }
        }
    }

    @Test
    void mergeKeepsTheSavedOrderAndPlacesNewKeysByTheirDefaultNeighbor() {
        List<String> defaults = List.of("a", "b", "c", "d");
        assertThat(LayerOrder.merge(List.of("c", "a", "gone"), defaults)).containsExactly("c", "d", "a", "b");
        assertThat(LayerOrder.merge(List.of(), defaults)).containsExactlyElementsOf(defaults);
        assertThat(LayerOrder.merge(List.of("d", "c", "b", "a"), defaults)).containsExactly("d", "c", "b", "a");
    }

    @Test
    void decodeReadsWhatEncodeWrites() {
        List<String> order = List.of("usgsImagery", "esriSatellite", "custom:My, WMS:12");
        assertThat(LayerOrder.decode(LayerOrder.encode(order))).containsExactlyElementsOf(order);
        assertThat(LayerOrder.decode("")).isEmpty();
    }
}
