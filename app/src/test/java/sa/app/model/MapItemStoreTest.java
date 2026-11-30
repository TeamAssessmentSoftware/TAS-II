package sa.app.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import sa.core.cot.CotEvent;
import sa.core.cot.XmlElement;

/** Tests the map store's item history and undo. */
class MapItemStoreTest {

    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");

    private static MapItem item(double lat, Instant time, MapItem.Origin origin) {
        XmlElement detail = new XmlElement("detail", Map.of(),
            List.of(XmlElement.of("contact", Map.of("callsign", "Boat"))), "");
        CotEvent e = new CotEvent("boat", "a-h-S", "h-e", time, time, time.plus(Duration.ofDays(1)), lat, -122,
            CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
        return MapItem.from(e, origin);
    }

    @Test
    void undoPutsBackTheVersionBeforeTheLastUpdate() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapItemStore store = new MapItemStore();
            store.put(item(47.0, T0, MapItem.Origin.MINE));
            store.put(item(47.1, T0.plusSeconds(10), MapItem.Origin.MINE));
            store.put(item(47.2, T0.plusSeconds(20), MapItem.Origin.MINE));
            assertThat(store.history("boat")).extracting(i -> i.position().latitude()).containsExactly(47.1, 47.0);
            Instant now = T0.plusSeconds(30);
            assertThat(store.undo("boat", now)).isTrue();
            MapItem back = store.get("boat").orElseThrow();
            assertThat(back.position().latitude()).isEqualTo(47.1);
            assertThat(back.lastEvent().time()).isEqualTo(now);
            assertThat(store.undo("boat", now)).isTrue();
            assertThat(store.get("boat").orElseThrow().position().latitude()).isEqualTo(47.0);
            assertThat(store.undo("boat", now)).isFalse();
        });
    }

    @Test
    void aReceivedItemIsRestoredWithItsOwnReportTime() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapItemStore store = new MapItemStore();
            store.put(item(47.0, T0, MapItem.Origin.MESH));
            store.put(item(47.5, T0, MapItem.Origin.MESH));
            assertThat(store.undo("boat", T0.plusSeconds(99))).isTrue();
            assertThat(store.get("boat").orElseThrow().lastEvent().time()).isEqualTo(T0);
            assertThat(store.get("boat").orElseThrow().position().latitude()).isEqualTo(47.0);
        });
    }

    @Test
    void removingAnItemForgetsItsHistory() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            MapItemStore store = new MapItemStore();
            store.put(item(47.0, T0, MapItem.Origin.MINE));
            store.put(item(47.1, T0.plusSeconds(1), MapItem.Origin.MINE));
            store.remove("boat");
            assertThat(store.history("boat")).isEmpty();
            assertThat(store.undo("boat", T0)).isFalse();
        });
    }

    @Test
    void staleOutFollowsTheControlPreferences() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Instant late = T0.plus(Duration.ofDays(1)).plus(Duration.ofMinutes(31));
            MapItemStore store = new MapItemStore();
            store.put(item(47.0, T0, MapItem.Origin.MESH));
            store.sweep(late, false, true, Duration.ofMinutes(30));
            assertThat(store.get("boat")).isPresent();
            store.sweep(late, true, false, Duration.ofMinutes(60));
            assertThat(store.get("boat")).isPresent();
            store.sweep(late, true, false, Duration.ofMinutes(30));
            assertThat(store.get("boat")).isEmpty();
            CotEvent u = new CotEvent("thing", "a-u-G", "h-e", T0, T0, T0.plus(Duration.ofDays(1)), 47, -122,
                CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, new XmlElement("detail", Map.of(), List.of(), ""),
                null, null, null);
            store.put(MapItem.from(u, MapItem.Origin.MESH));
            store.sweep(late, true, false, Duration.ofMinutes(30));
            assertThat(store.get("thing")).isPresent();
            store.sweep(late, false, true, Duration.ofMinutes(30));
            assertThat(store.get("thing")).isEmpty();
        });
    }
}
