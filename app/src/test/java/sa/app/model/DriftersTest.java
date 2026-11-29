package sa.app.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.TakRoutes;
import sa.core.cot.XmlElement;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Tests moving drifting items on a heading and along a route. */
class DriftersTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("ANDROID-me", "VIPER", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "test");
    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");
    private static final GeoPoint START = GeoPoint.of(47.0, -122.0);

    private MapItemStore store;
    private Drifters drifters;

    private void onEdt(Runnable r) throws Exception {
        SwingUtilities.invokeAndWait(r);
    }

    private void start(MapItem.Origin origin) throws Exception {
        onEdt(() -> {
            store = new MapItemStore();
            drifters = new Drifters(store);
            XmlElement detail = new XmlElement("detail", Map.of(),
                List.of(XmlElement.of("contact", Map.of("callsign", "Boat"))), "");
            CotEvent e = new CotEvent("boat", "a-h-S", "h-e", T0, T0, T0.plus(Duration.ofDays(1)), START.latitude(),
                START.longitude(), CotEvent.UNKNOWN, CotEvent.UNKNOWN, CotEvent.UNKNOWN, detail, null, null, null);
            store.put(MapItem.from(e, origin));
        });
    }

    private GeoPoint boat() {
        return store.get("boat").orElseThrow().position();
    }

    @Test
    void aHeadingMovesAtTheSetSpeed() throws Exception {
        start(MapItem.Origin.MINE);
        onEdt(() -> {
            drifters.set("boat", new Drifters.Setup(36, Drifters.Unit.KMH, 90, null, 0), T0);
            drifters.step(T0.plusSeconds(10));
            Geodesy.Inverse moved = Geodesy.inverse(START, boat());
            assertThat(moved.distanceMeters()).isCloseTo(100, within(0.01));
            assertThat(moved.initialBearing()).isCloseTo(90, within(0.01));
            assertThat(store.get("boat").orElseThrow().lastEvent().detailChild("track").map(t -> t.attr("course")))
                .contains("90.0");
        });
    }

    @Test
    void aDelayPausingAndResettingHoldTheItem() throws Exception {
        start(MapItem.Origin.MINE);
        onEdt(() -> {
            drifters.set("boat", new Drifters.Setup(10, Drifters.Unit.MPS, 0, null, 5), T0);
            drifters.step(T0.plusSeconds(3));
            assertThat(boat()).isEqualTo(START);
            drifters.step(T0.plusSeconds(8));
            assertThat(Geodesy.inverse(START, boat()).distanceMeters()).isCloseTo(30, within(0.01));
            drifters.pause("boat");
            drifters.step(T0.plusSeconds(20));
            assertThat(Geodesy.inverse(START, boat()).distanceMeters()).isCloseTo(30, within(0.01));
            drifters.resume("boat", T0.plusSeconds(20));
            drifters.step(T0.plusSeconds(22));
            assertThat(Geodesy.inverse(START, boat()).distanceMeters()).isCloseTo(50, within(0.01));
            drifters.reset("boat", T0.plusSeconds(22));
            assertThat(boat()).isEqualTo(START);
            assertThat(drifters.get("boat").orElseThrow().state()).isEqualTo(Drifters.State.WAITING);
        });
    }

    @Test
    void aRouteIsFollowedToItsEndAndStops() throws Exception {
        start(MapItem.Origin.MINE);
        List<GeoPoint> pts = List.of(GeoPoint.of(47.001, -122.0), GeoPoint.of(47.001, -121.998));
        List<TakRoutes.Point> points = List.of(new TakRoutes.Point("p1", true, "SP", pts.get(0)),
            new TakRoutes.Point("p2", true, "VDO", pts.get(1)));
        CotEvent route = TakRoutes.write(new TakRoutes.Route("r1", "Route 1", points, 0xFFFFFFFF, 3f,
            TakRoutes.Plan.DEFAULT), ME, T0);
        onEdt(() -> {
            store.put(MapItem.from(route, MapItem.Origin.MINE));
            drifters.set("boat", new Drifters.Setup(20, Drifters.Unit.MPS, 0, "r1", 0), T0);
            drifters.step(T0.plusSeconds(1000));
            assertThat(Geodesy.inverse(pts.get(1), boat()).distanceMeters()).isLessThan(0.001);
            assertThat(drifters.get("boat").orElseThrow().state()).isEqualTo(Drifters.State.STOPPED);
            assertThat(drifters.movement(drifters.get("boat").orElseThrow())).isEqualTo("Route Route 1");
        });
    }

    @Test
    void aReceivedItemKeepsItsReportTimeSoTheNextReportReplacesTheEstimate() throws Exception {
        start(MapItem.Origin.MESH);
        onEdt(() -> {
            drifters.set("boat", new Drifters.Setup(10, Drifters.Unit.MPS, 180, null, 0), T0);
            drifters.step(T0.plusSeconds(60));
            assertThat(store.get("boat").orElseThrow().lastEvent().time()).isEqualTo(T0);
            assertThat(store.get("boat").orElseThrow().origin()).isEqualTo(MapItem.Origin.MESH);
        });
    }

    @Test
    void removingTheItemDropsItsDrifter() throws Exception {
        start(MapItem.Origin.MINE);
        onEdt(() -> {
            drifters.set("boat", new Drifters.Setup(10, Drifters.Unit.MPS, 0, null, 0), T0);
            store.remove("boat");
            assertThat(drifters.all()).isEmpty();
        });
    }
}
