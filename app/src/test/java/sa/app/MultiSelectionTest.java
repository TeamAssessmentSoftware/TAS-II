package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import sa.app.model.MultiSelection;
import sa.core.geo.GeoPoint;

class MultiSelectionTest {

    @Test
    void pointsInsideAConcaveOutlineAreFound() {
        List<GeoPoint> u = List.of(GeoPoint.of(0, 0), GeoPoint.of(0, 3), GeoPoint.of(3, 3), GeoPoint.of(3, 2),
            GeoPoint.of(1, 2), GeoPoint.of(1, 1), GeoPoint.of(3, 1), GeoPoint.of(3, 0));
        assertThat(MultiSelection.contains(u, GeoPoint.of(0.5, 1.5))).isTrue();
        assertThat(MultiSelection.contains(u, GeoPoint.of(2, 0.5))).isTrue();
        assertThat(MultiSelection.contains(u, GeoPoint.of(2, 1.5))).isFalse();
        assertThat(MultiSelection.contains(u, GeoPoint.of(5, 5))).isFalse();
    }
}
