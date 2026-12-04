package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CotCodecTest {

    // SA message as ATAK sends it on the mesh.
    private static final String SA = CotXml.HEADER + "\n"
        + "<event version=\"2.0\" uid=\"ANDROID-abc123\" type=\"a-f-G-U-C\" how=\"m-g\""
        + " time=\"2026-11-27T12:00:00.000Z\" start=\"2026-11-27T12:00:00.000Z\" stale=\"2026-11-27T12:06:00.000Z\">"
        + "<point lat=\"47.25\" lon=\"-122.5\" hae=\"12.3\" ce=\"9.9\" le=\"9999999.0\"/>"
        + "<detail><takv device=\"Pixel\" platform=\"ATAK-CIV\" os=\"35\" version=\"5.5.1\"/>"
        + "<contact endpoint=\"*:-1:stcp\" callsign=\"VIPER\"/><uid Droid=\"VIPER\"/>"
        + "<precisionlocation altsrc=\"GPS\" geopointsrc=\"GPS\"/><__group role=\"Team Member\" name=\"Cyan\"/>"
        + "<status battery=\"87\"/><track course=\"271.5\" speed=\"1.25\"/>"
        + "<remarks>bridge &amp; gate &lt;north&gt;</remarks></detail></event>";

    @Test
    void readsAnSaMessage() {
        CotEvent e = CotXml.parse(SA);
        assertThat(e.uid()).isEqualTo("ANDROID-abc123");
        assertThat(e.type()).isEqualTo("a-f-G-U-C");
        assertThat(e.lat()).isEqualTo(47.25);
        assertThat(e.le()).isEqualTo(CotEvent.UNKNOWN);
        assertThat(e.callsign()).contains("VIPER");
        assertThat(e.detailChild("remarks").orElseThrow().text()).isEqualTo("bridge & gate <north>");
        assertThat(e.stale()).isEqualTo(Instant.parse("2026-11-27T12:06:00Z"));
        assertThat(Affiliation.of(e.type())).contains(Affiliation.FRIEND);
    }

    @Test
    void xmlRoundTripKeepsEverything() {
        CotEvent e = CotXml.parse(SA);
        CotEvent again = CotXml.parse(CotXml.write(e));
        assertThat(again).isEqualTo(e);
        assertThat(CotXml.write(again)).isEqualTo(CotXml.write(e));
    }

    @Test
    void protobufRoundTripKeepsEverything() {
        CotEvent e = CotXml.parse(SA);
        byte[] mesh = TakProtocol.encodeMesh(e, 1);
        assertThat(mesh[0] & 0xff).isEqualTo(0xbf);
        assertThat(mesh[1]).isEqualTo((byte) 1);
        assertThat(mesh[2] & 0xff).isEqualTo(0xbf);
        CotEvent back = TakProtocol.decodeMesh(mesh, mesh.length);
        assertThat(back.uid()).isEqualTo(e.uid());
        assertThat(back.time()).isEqualTo(e.time());
        assertThat(back.lat()).isEqualTo(e.lat());
        assertThat(back.callsign()).contains("VIPER");
        // Same children, though typed ones come first.
        assertThat(back.detail().children()).containsExactlyInAnyOrderElementsOf(e.detail().children());
    }

    @Test
    void typedFieldsAreUsedOnlyWhenLossless() {
        CotEvent e = CotXml.parse(SA.replace("speed=\"1.25\"", "speed=\"1.250\""));
        CotEvent back = TakProtocol.decodeMesh(TakProtocol.encodeMesh(e, 1), TakProtocol.encodeMesh(e, 1).length);
        assertThat(back.detailChild("track").orElseThrow().attr("speed")).isEqualTo("1.250");
    }

    @Test
    void meshAcceptsPlainXml() {
        byte[] bytes = SA.getBytes(StandardCharsets.UTF_8);
        assertThat(TakProtocol.decodeMesh(bytes, bytes.length).uid()).isEqualTo("ANDROID-abc123");
    }

    @Test
    void refusesExternalEntities() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE e [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
            + "<event version=\"2.0\" uid=\"&x;\" type=\"a-f-G\" time=\"2026-11-27T12:00:00Z\""
            + " start=\"2026-11-27T12:00:00Z\" stale=\"2026-11-27T12:00:00Z\"><point lat=\"0\" lon=\"0\"/></event>";
        assertThatThrownBy(() -> CotXml.parse(xxe)).isInstanceOf(CotFormatException.class);
    }

    @Test
    void refusesBrokenInput() {
        assertThatThrownBy(() -> CotXml.parse("<event/>")).isInstanceOf(CotFormatException.class);
        assertThatThrownBy(() -> CotXml.parse(SA.replace("lat=\"47.25\"", "lat=\"north\"")))
            .isInstanceOf(CotFormatException.class);
        assertThatThrownBy(() -> CotXml.parse(SA.replace("lat=\"47.25\"", "lat=\"147.25\"")))
            .isInstanceOf(CotFormatException.class);
        byte[] truncated = {(byte) 0xbf, 1, (byte) 0xbf, 0x12, 0x7f, 0x0a};
        assertThatThrownBy(() -> TakProtocol.decodeMesh(truncated, truncated.length))
            .isInstanceOf(CotFormatException.class);
    }

    @Test
    void deepNestingIsRefusedNotOverflowed() {
        StringBuilder deep = new StringBuilder("<x>".repeat(20_000)).append("</x>".repeat(20_000));
        String xml = SA.replace("<remarks>", deep + "<remarks>");
        // The JDK parser caps depth at 100.
        assertThatThrownBy(() -> CotXml.parse(xml)).isInstanceOf(CotFormatException.class);
        String fine = SA.replace("<remarks>", "<a><b><c/></b></a><remarks>");
        assertThat(CotXml.parse(fine).detailChild("a")).isPresent();
    }

    @Test
    void writesTimesTheWayTakClientsDo() {
        assertThat(CotXml.formatTime(Instant.parse("2026-11-27T01:02:03.456789Z")))
            .isEqualTo("2026-11-27T01:02:03.456Z");
        assertThat(CotXml.plain(1.0E-7)).isEqualTo("0.0000001");
        assertThat(CotXml.plain(9_999_999)).isEqualTo("9999999.0");
    }

    @Test
    void beaconCarriesTypeEmailAndUnitReference() {
        CotBuilders.Identity id = new CotBuilders.Identity("TAS2-me", "ME", "Cyan", "Team Member", "pc", "linux",
            "TAS II", "0.1", "a-f-A", "me@example.org", "12345");
        CotEvent e = CotBuilders.selfSa(id, 1, 2, 3, true, Instant.parse("2026-11-29T00:00:00Z"));
        assertThat(e.type()).isEqualTo("a-f-A");
        assertThat(e.detailChild("contact").orElseThrow().attr("emailAddress")).isEqualTo("me@example.org");
        assertThat(e.detailChild("vmf").orElseThrow().attr("urn")).isEqualTo("12345");
        CotEvent plain = CotXml.parse(CotXml.write(CotBuilders.selfSa(new CotBuilders.Identity("TAS2-me", "ME", "Cyan",
            "Team Member", "pc", "linux", "TAS II", "0.1"), 1, 2, 3, true, Instant.parse("2026-11-29T00:00:00Z"))));
        assertThat(plain.type()).isEqualTo("a-f-G-U-C");
        assertThat(plain.detailChild("vmf")).isEmpty();
    }
}
