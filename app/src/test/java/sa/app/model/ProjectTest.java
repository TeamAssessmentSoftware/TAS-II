package sa.app.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.TakRoutes;
import sa.core.cot.XmlElement;
import sa.core.geo.GeoPoint;

/** Tests that projects round trip what they keep and drop the rest. */
class ProjectTest {

    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final CotBuilders.Identity ME = id("TAS2-me", "ME");
    private static final CotBuilders.Identity THEM = id("ANDROID-them", "THEM");

    private static CotBuilders.Identity id(String uid, String callsign) {
        return new CotBuilders.Identity(uid, callsign, "Cyan", "Team Member", "pc", "linux", "TAS II", "0.1");
    }

    // Received marker without archive, which projects drop.
    private static CotEvent withoutArchive(CotEvent e) {
        List<XmlElement> d = e.detail().children().stream().filter(x -> !x.name().equals("archive")).toList();
        return e.withDetail(new XmlElement("detail", Map.of(), d, ""));
    }

    @Test
    void keptItemsComeBackAsTheyWere(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("p.tasii");
        TakRoutes.Route route = new TakRoutes.Route("route-1", "Route 1", List.of(
            new TakRoutes.Point("a", true, "Route 1 SP", GeoPoint.of(38.89, -77.05)),
            new TakRoutes.Point("b", true, "VDO", GeoPoint.of(38.90, -77.00))), -1, 3f, TakRoutes.Plan.DEFAULT);
        MapItem mine = MapItem.from(CotBuilders.marker("m-1", "a-h-G", "Hostile 1", 38.9, -77.0, "dug in", ME, NOW),
            MapItem.Origin.MINE);
        MapItem forged = MapItem.from(CotBuilders.marker("m-2", "a-f-G", "Theirs", 38.9, -77.1, "", THEM, NOW),
            MapItem.Origin.MINE);
        MapItem receivedRoute = MapItem.from(TakRoutes.write(route, THEM, NOW), MapItem.Origin.MESH);
        MapItem passing = MapItem.from(withoutArchive(CotBuilders.marker("m-3", "a-u-G", "Passing", 38.8, -77.0, "",
            THEM, NOW)), MapItem.Origin.MESH);
        MapItem contact = MapItem.from(CotBuilders.selfSa(THEM, "10.0.0.9:4242:tcp", 38.8, -77.0, 0, false, NOW),
            MapItem.Origin.MESH);
        MapItem kml = MapItem.from(CotBuilders.spot("kml-ab12-0", "Alpha", 38.8977, -77.0365, -1, false, "HQ", ME, NOW),
            MapItem.Origin.FILE);

        SwingUtilities.invokeAndWait(() -> {
            MapItemStore store = new MapItemStore();
            FileOverlays files = new FileOverlays();
            store.putAll(List.of(mine, forged, receivedRoute, passing, contact, kml));
            store.setHidden("m-1", true);
            files.add(new FileOverlays.Overlay("ab12", "sample.kml", List.of("kml-ab12-0")));
            try {
                Project.save(file, store, files);
                Project.Content back = Project.read(file, ME.uid());
                assertThat(back.items()).extracting(MapItem::uid)
                    .containsExactlyInAnyOrder("m-1", "m-2", "route-1", "kml-ab12-0");
                MapItem m1 = back.items().stream().filter(i -> i.uid().equals("m-1")).findFirst().orElseThrow();
                assertThat(m1.origin()).isEqualTo(MapItem.Origin.MINE);
                assertThat(m1.remarks()).isEqualTo("dug in");
                assertThat(m1.position().latitude()).isEqualTo(38.9);
                // Someone else's item marked mine loads as a file item.
                assertThat(back.items().stream().filter(i -> i.uid().equals("m-2")).findFirst().orElseThrow().origin())
                    .isEqualTo(MapItem.Origin.FILE);
                assertThat(back.items().stream().filter(i -> i.uid().equals("route-1")).findFirst().orElseThrow()
                    .shapeOrNull().lines().get(0)).isEqualTo(route.line());
                assertThat(back.hidden()).containsExactly("m-1");
                assertThat(back.overlays()).containsExactly(new FileOverlays.Overlay("ab12", "sample.kml",
                    List.of("kml-ab12-0")));
                assertThat(Files.list(dir)).containsExactly(file);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test
    void notAProjectIsRefused(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("x.tasii");
        Files.writeString(file, "<kml/>");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Project.read(file, "me"))
            .isInstanceOf(java.io.IOException.class);
    }

    @Test
    void theBannerComesBackWithItsColor(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("banner." + Project.EXTENSION);
        SwingUtilities.invokeAndWait(() -> {
            try {
                Project.save(file, new MapItemStore(), new FileOverlays(), "UNCLASSIFIED // FOUO", 0xFF007A33);
                Project.Content back = Project.read(file, ME.uid());
                assertThat(back.banner()).isEqualTo("UNCLASSIFIED // FOUO");
                assertThat(back.bannerArgb()).isEqualTo(0xFF007A33);
                Project.save(file, new MapItemStore(), new FileOverlays());
                assertThat(Project.read(file, ME.uid()).banner()).isEmpty();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }
}
