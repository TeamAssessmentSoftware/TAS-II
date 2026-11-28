package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import sa.core.geo.GeoPoint;
import sa.core.gpx.Gpx;

/** Route CoT survives our writer and reader, and the GPX export holds the same points when the JDK reads it. */
class TakRoutesTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("TAS2-test", "TEST", "Cyan", "Team Member",
        "TAS II", "test", "0.1", "Linux");
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    private static TakRoutes.Route route() {
        TakRoutes.Plan plan = new TakRoutes.Plan("Walking", "Exfil", "Secondary", "Descending Check Points", "On Foot",
            "Exfil", "CP");
        return new TakRoutes.Route("route-1", "Patrol <North>", List.of(
            new TakRoutes.Point("p1", true, "CP1", GeoPoint.of(38.8895, -77.0353)),
            new TakRoutes.Point("p2", false, "", GeoPoint.of(38.8899, -77.0090)),
            new TakRoutes.Point("p3", true, "CP2", GeoPoint.of(38.8977, -77.0365))), 0xFFFF7700, 3f, plan);
    }

    // ATAK CIV 5.6 re-sent our Route 1 over TCP after receiving it (atak56/README.md)
    private static TakRoutes.Route atakRoute() throws Exception {
        try (var in = TakRoutesTest.class.getResourceAsStream("/atak56/route.xml")) {
            return TakRoutes.read(CotXml.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8))).orElseThrow();
        }
    }

    @Test
    void atakRouteReadsAsAtakShowedIt() throws Exception {
        TakRoutes.Route r = atakRoute();
        // ATAK listed it as Route 1 and labelled its points Route 1 SP, CP1, CP2 and VDO
        assertThat(r.name()).isEqualTo("Route 1");
        assertThat(r.points()).extracting(TakRoutes.Point::name).containsExactly("Route 1 SP", "CP1", "CP2", "VDO");
        assertThat(r.points()).allMatch(TakRoutes.Point::checkpoint);
        assertThat(r.plan()).isEqualTo(TakRoutes.Plan.DEFAULT);
        assertThat(r.colorArgb()).isEqualTo(0xFFFFFFFF);
        // ATAK sends routes at 0,0; the line starts at its first link
        assertThat(r.points().get(0).at().latitude()).isEqualTo(38.8921874);
        assertThat(r.points().get(0).at().longitude()).isEqualTo(-77.0537951);
    }

    @Test
    void newRoutesAreNamedAsAtakNamesThem() throws Exception {
        TakRoutes.Route atak = atakRoute();
        assertThat(TakRoutes.names("Route 1", atak.points().size(), TakRoutes.Plan.DEFAULT))
            .isEqualTo(atak.points().stream().map(TakRoutes.Point::name).toList());
    }

    @Test
    void writtenRouteReadsBackWhole() {
        TakRoutes.Route r = route();
        CotEvent e = CotXml.parse(CotXml.write(TakRoutes.write(r, ME, NOW)));
        assertThat(e.type()).isEqualTo("b-m-r");
        TakRoutes.Route back = TakRoutes.read(e).orElseThrow();
        assertThat(back).isEqualTo(r);
        // the creator's own link is not a route point
        assertThat(back.points()).hasSize(3);
    }

    @Test
    void routeDrawsAsItsLine() {
        TakGraphics.Shape s = TakGraphics.shape(TakRoutes.write(route(), ME, NOW)).orElseThrow();
        assertThat(s.kind()).isEqualTo(TakGraphics.ShapeKind.POLYLINE);
        assertThat(s.lines().get(0)).isEqualTo(route().line());
        assertThat(s.strokeArgb()).isEqualTo(0xFFFF7700);
    }

    @Test
    void gpxHoldsEveryPointAndNamesTheCheckpoints() throws Exception {
        TakRoutes.Route r = route();
        String gpx = Gpx.route(r, "TAS II test", NOW);
        var doc = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder()
            .parse(new ByteArrayInputStream(gpx.getBytes(StandardCharsets.UTF_8)));
        NodeList rtept = doc.getElementsByTagNameNS("http://www.topografix.com/GPX/1/1", "rtept");
        assertThat(rtept.getLength()).isEqualTo(r.points().size());
        for (int i = 0; i < rtept.getLength(); i++) {
            Element p = (Element) rtept.item(i);
            assertThat(Double.parseDouble(p.getAttribute("lat"))).isEqualTo(r.points().get(i).at().latitude());
            assertThat(Double.parseDouble(p.getAttribute("lon"))).isEqualTo(r.points().get(i).at().longitude());
        }
        NodeList wpt = doc.getElementsByTagNameNS("http://www.topografix.com/GPX/1/1", "wpt");
        assertThat(wpt.getLength()).isEqualTo(2);
        assertThat(((Element) wpt.item(1)).getElementsByTagNameNS("*", "name").item(0).getTextContent()).isEqualTo("CP2");
        assertThat(doc.getElementsByTagNameNS("*", "name").item(0).getTextContent()).isEqualTo(r.name());
    }
}
