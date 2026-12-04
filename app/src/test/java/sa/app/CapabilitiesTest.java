package sa.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import sa.app.maps.Capabilities;

class CapabilitiesTest {

    @Test
    void readsWmsAndWmtsLayerNames() throws Exception {
        String wms = "<WMS_Capabilities version=\"1.3.0\" xmlns=\"http://www.opengis.net/wms\"><Capability><Layer>"
            + "<Title>Root</Title><Layer><Name>roads</Name></Layer><Layer><Name>rivers</Name></Layer></Layer>"
            + "</Capability></WMS_Capabilities>";
        assertThat(Capabilities.parse(wms.getBytes(StandardCharsets.UTF_8), false).layers())
            .containsExactly("roads", "rivers");
        String wmts = "<Capabilities xmlns=\"http://www.opengis.net/wmts/1.0\" xmlns:ows=\"http://www.opengis.net/ows/1.1\">"
            + "<Contents><Layer><ows:Identifier>topo</ows:Identifier><TileMatrixSetLink><TileMatrixSet>GoogleMaps"
            + "</TileMatrixSet></TileMatrixSetLink></Layer><TileMatrixSet><ows:Identifier>GoogleMaps</ows:Identifier>"
            + "</TileMatrixSet></Contents></Capabilities>";
        Capabilities.Offer o = Capabilities.parse(wmts.getBytes(StandardCharsets.UTF_8), true);
        assertThat(o.layers()).containsExactly("topo");
        assertThat(o.matrixSets()).containsExactly("GoogleMaps");
    }

    @Test
    void refusesDocumentsThatDeclareEntities() {
        String evil = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
            + "<WMS_Capabilities><Layer><Name>&e;</Name></Layer></WMS_Capabilities>";
        assertThatThrownBy(() -> Capabilities.parse(evil.getBytes(StandardCharsets.UTF_8), false))
            .hasMessageContaining("Cannot read");
    }
}
