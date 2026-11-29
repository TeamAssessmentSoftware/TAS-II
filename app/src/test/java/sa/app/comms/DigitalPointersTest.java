package sa.app.comms;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import sa.app.model.MapItem;
import sa.app.model.MapItemStore;
import sa.app.model.Project;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.CotXml;
import sa.core.geo.GeoPoint;

/** Tests placing, resending and removing our digital pointers. */
class DigitalPointersTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("ANDROID-me", "VIPER", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "test");

    private final List<CotEvent> sent = new ArrayList<>();
    private MapItemStore store;
    private DigitalPointers pointers;

    private void onEdt(Runnable r) throws Exception {
        SwingUtilities.invokeAndWait(r);
    }

    private void start() throws Exception {
        onEdt(() -> {
            store = new MapItemStore();
            pointers = new DigitalPointers(() -> ME, sent::add, store);
        });
    }

    @Test
    void placingAPointerSendsItTheWayAtakNamesIt() throws Exception {
        start();
        onEdt(() -> pointers.place(2, new GeoPoint(38.9, -77.03, 41.0)));
        assertThat(sent).hasSize(1);
        CotEvent e = CotXml.parse(CotXml.write(sent.get(0)));
        assertThat(e.uid()).isEqualTo("ANDROID-me.SPI2");
        assertThat(e.type()).isEqualTo("b-m-p-s-p-i");
        assertThat(e.how()).isEqualTo("h-e");
        assertThat(e.callsign()).contains("VIPER.DP2");
        assertThat(e.detailChild("link").map(l -> l.attr("uid"))).contains("ANDROID-me");
        assertThat(e.detailChild("link").map(l -> l.attr("relation"))).contains("p-p");
        assertThat(e.detailChild("archive")).isEmpty();
        assertThat(Duration.between(e.start(), e.stale())).isEqualTo(DigitalPointers.STALE);
        assertThat(e.latitude()).isEqualTo(38.9);
        assertThat(e.longitude()).isEqualTo(-77.03);
        onEdt(() -> assertThat(store.get("ANDROID-me.SPI2")).isPresent());
    }

    @Test
    void placedPointersAreSentAgainUntilRemoved() throws Exception {
        start();
        onEdt(() -> {
            pointers.place(1, GeoPoint.of(10, 20));
            pointers.place(3, GeoPoint.of(11, 21));
            pointers.sendAll();
        });
        assertThat(sent).extracting(CotEvent::uid)
            .containsExactly("ANDROID-me.SPI1", "ANDROID-me.SPI3", "ANDROID-me.SPI1", "ANDROID-me.SPI3");
        sent.clear();
        onEdt(() -> {
            pointers.remove(1);
            pointers.sendAll();
        });
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).uid()).isEqualTo("ANDROID-me.SPI1");
        assertThat(sent.get(0).stale()).isEqualTo(sent.get(0).start());
        assertThat(sent.get(1).uid()).isEqualTo("ANDROID-me.SPI3");
        onEdt(() -> {
            assertThat(pointers.isPlaced(1)).isFalse();
            assertThat(store.get("ANDROID-me.SPI1")).isEmpty();
        });
    }

    @Test
    void clearingTheMapTakesPointersDownForEveryone() throws Exception {
        start();
        onEdt(() -> {
            pointers.place(1, GeoPoint.of(10, 20));
            pointers.place(2, GeoPoint.of(12, 22));
        });
        sent.clear();
        onEdt(() -> store.removeAll(store.all().stream().map(MapItem::uid).toList()));
        assertThat(sent).extracting(CotEvent::uid).containsExactly("ANDROID-me.SPI1", "ANDROID-me.SPI2");
        assertThat(sent).allSatisfy(e -> assertThat(e.stale()).isEqualTo(e.start()));
        onEdt(() -> assertThat(pointers.isPlaced(1) || pointers.isPlaced(2)).isFalse());
    }

    @Test
    void aPointerMovedByAnotherToolIsSentFromItsNewPlace() throws Exception {
        start();
        onEdt(() -> pointers.place(1, GeoPoint.of(10, 20)));
        sent.clear();
        CotEvent moved = CotBuilders.digitalPointer(ME, 1, 15, 25, DigitalPointers.STALE, java.time.Instant.now());
        onEdt(() -> {
            store.put(MapItem.from(moved, MapItem.Origin.MINE));
            pointers.sendAll();
        });
        assertThat(sent).isNotEmpty();
        assertThat(sent).allSatisfy(e -> assertThat(e.latitude()).isEqualTo(15.0));
    }

    @Test
    void ourPointersAreNotSavedInTheProject() throws Exception {
        start();
        onEdt(() -> {
            pointers.place(1, GeoPoint.of(10, 20));
            assertThat(Project.keeps(store.get("ANDROID-me.SPI1").orElseThrow())).isFalse();
        });
    }
}
