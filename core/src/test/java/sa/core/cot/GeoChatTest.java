package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Our GeoChat messages read back the same through XML and TAK Protocol, and receipts are not messages. */
class GeoChatTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("TAS2-me", "ME", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "0.1.0");

    @Test
    void allChatRoomsMessageRoundTrips() {
        CotEvent e = GeoChat.message(ME, GeoChat.ALL_CHAT_ROOMS, GeoChat.ALL_CHAT_ROOMS, "radio check <ok> & out",
            38.89, -77.03, Instant.parse("2026-11-28T10:00:00Z"));
        assertThat(e.type()).isEqualTo("b-t-f");
        assertThat(e.uid()).startsWith("GeoChat.TAS2-me.All Chat Rooms.");
        byte[] mesh = TakProtocol.encodeMesh(e, 1);
        for (CotEvent back : new CotEvent[] {CotXml.parse(CotXml.write(e)), TakProtocol.decodeMesh(mesh, mesh.length)}) {
            GeoChat.Message m = GeoChat.read(back).orElseThrow();
            assertThat(m.text()).isEqualTo("radio check <ok> & out");
            assertThat(m.conversationId()).isEqualTo(GeoChat.ALL_CHAT_ROOMS);
            assertThat(m.senderUid()).isEqualTo("TAS2-me");
            assertThat(m.senderCallsign()).isEqualTo("ME");
        }
    }

    @Test
    void readsAtakAllChatRoomsMessage() throws java.io.IOException {
        // sent from ATAK 5.6's All Chat Rooms on 2026-11-28 and caught on the chat group 224.10.10.1:17012
        byte[] b;
        try (java.io.InputStream in = GeoChatTest.class.getResourceAsStream("/atak56/chat-all-rooms.bin")) {
            b = in.readAllBytes();
        }
        GeoChat.Message m = GeoChat.read(TakProtocol.decodeMesh(b, b.length)).orElseThrow();
        assertThat(m.text()).isEqualTo("Direct test two from ATAK");
        assertThat(m.senderCallsign()).isEqualTo("BADER");
        assertThat(m.conversationId()).isEqualTo(GeoChat.ALL_CHAT_ROOMS);
        assertThat(m.senderUid()).isEqualTo("ANDROID-45e586ae9f55195b");
    }

    @Test
    void receiptsAreChatTrafficButNotMessages() {
        CotEvent e = GeoChat.message(ME, "ANDROID-1", "BADER", "hi", 0, 0, Instant.now());
        CotEvent receipt = new CotEvent(e.uid(), "b-t-f-d", e.how(), e.time(), e.start(), e.stale(), 0, 0,
            e.hae(), e.ce(), e.le(), e.detail(), null, null, null);
        assertThat(GeoChat.isChatTraffic(receipt)).isTrue();
        assertThat(GeoChat.read(receipt)).isEmpty();
    }
}
