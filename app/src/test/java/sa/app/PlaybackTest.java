package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import sa.app.model.Playback;
import sa.core.geo.GeoPoint;

class PlaybackTest {

    @Test
    void replaysEachItemWhereItWasAtTheMoment() {
        Playback p = new Playback();
        Instant t0 = Instant.parse("2026-11-29T10:00:00Z");
        p.record("a", "Alpha", GeoPoint.of(1, 1), t0);
        p.record("a", "Alpha", GeoPoint.of(2, 2), t0.plusSeconds(60));
        p.record("b", "Bravo", GeoPoint.of(5, 5), t0.plusSeconds(30));
        assertThat(p.span()).containsExactly(t0, t0.plusSeconds(60));
        assertThat(p.at(t0.plusSeconds(10))).extracting(Playback.Ghost::uid).containsExactly("a");
        assertThat(p.at(t0.plusSeconds(45))).hasSize(2);
        assertThat(p.at(t0.plusSeconds(90)).stream().filter(g -> g.uid().equals("a")).findFirst().orElseThrow().point())
            .isEqualTo(GeoPoint.of(2, 2));
        assertThat(p.cursor()).isNull();
    }
}
