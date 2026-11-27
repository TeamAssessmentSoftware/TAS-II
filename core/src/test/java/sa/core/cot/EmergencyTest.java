package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Checks the ALERT pane's messages against ATAK's EmergencyManager format, which every TAK client reads. */
class EmergencyTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("ANDROID-me", "VIPER", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "dev");
    private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");

    @Test
    void beaconUsesAtaksUidTypeAndDetail() {
        CotEvent e = CotBuilders.emergency(ME, CotBuilders.Emergency.ALERT_911, "", 38.9, -77.0, NOW);
        assertThat(e.uid()).isEqualTo("ANDROID-me-9-1-1");
        assertThat(e.type()).isEqualTo("b-a-o-tbl");
        assertThat(e.stale()).isEqualTo(NOW.plusSeconds(10));
        XmlElement em = e.detailChild("emergency").orElseThrow();
        assertThat(em.attr("type")).isEqualTo("911 Alert");
        assertThat(em.text()).isEqualTo("VIPER");
        assertThat(e.detailChild("contact").orElseThrow().attr("callsign")).isEqualTo("VIPER-Alert");
        XmlElement link = e.detailChild("link").orElseThrow();
        assertThat(link.attr("uid")).isEqualTo("ANDROID-me");
        assertThat(link.attr("relation")).isEqualTo("p-p");
        // survives our own XML round trip, as it will on the wire
        assertThat(CotXml.parse(CotXml.write(e))).isEqualTo(e);
    }

    @Test
    void everyTypeHasAtaksCotType() {
        assertThat(CotBuilders.Emergency.RING_THE_BELL.cotType()).isEqualTo("b-a-o-pan");
        assertThat(CotBuilders.Emergency.GEOFENCE_BREACHED.cotType()).isEqualTo("b-a-g");
        assertThat(CotBuilders.Emergency.IN_CONTACT.cotType()).isEqualTo("b-a-o-opn");
        assertThat(CotBuilders.Emergency.CUSTOM.cotType()).isEqualTo("b-a-o-c");
    }

    @Test
    void cancelClearsTheSameUid() {
        CotEvent c = CotBuilders.emergencyCancel(ME, 38.9, -77.0, NOW);
        assertThat(c.uid()).isEqualTo("ANDROID-me-9-1-1");
        assertThat(c.type()).isEqualTo("b-a-o-can");
        XmlElement em = c.detailChild("emergency").orElseThrow();
        assertThat(em.attr("cancel")).isEqualTo("true");
        assertThat(em.text()).isEqualTo("VIPER");
    }
}
