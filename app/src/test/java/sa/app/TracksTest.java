package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import sa.app.model.Tracks;
import sa.core.geo.GeoPoint;

class TracksTest {

    @Test
    void recordsOnlyWhileOnAndOnlyRealMoves() {
        Tracks t = new Tracks();
        Instant now = Instant.parse("2026-11-29T00:00:00Z");
        t.record("a", GeoPoint.of(10, 20), now);
        assertThat(t.all()).isEmpty();
        t.start("a", "Alpha");
        t.record("a", GeoPoint.of(10, 20), now);
        t.record("a", GeoPoint.of(10.000001, 20), now);
        t.record("a", GeoPoint.of(10.01, 20), now);
        assertThat(t.all().get(0).fixes()).hasSize(2);
        assertThat(t.all().get(0).lengthMeters()).isBetween(1100.0, 1112.0);
        t.stop("a");
        t.record("a", GeoPoint.of(11, 20), now);
        assertThat(t.all().get(0).fixes()).hasSize(2);
        assertThat(t.all().get(0).recording()).isFalse();
    }

    @Test
    void dropsTheOldestFixesPastTheLimit() {
        Tracks t = new Tracks();
        t.start("a", "Alpha");
        for (int i = 0; i < Tracks.MAX_FIXES + 10; i++) {
            t.record("a", GeoPoint.of(0, i * 0.001), Instant.EPOCH);
        }
        assertThat(t.all().get(0).fixes()).hasSize(Tracks.MAX_FIXES);
        assertThat(t.all().get(0).fixes().get(0).point().longitude()).isCloseTo(0.010, org.assertj.core.data.Offset.offset(1e-9));
    }
}
