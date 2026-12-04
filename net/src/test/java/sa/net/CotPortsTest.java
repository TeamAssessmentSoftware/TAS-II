package sa.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.TakProtocol;

class CotPortsTest {

    private static CotEvent marker(String uid) {
        return CotBuilders.marker(uid, "a-h-G", "Target", 47.1, -122.2, "", new CotBuilders.Identity("other", "OTHER",
            "Cyan", "Team Member", "pc", "linux", "TAS II", "0.1"), Instant.parse("2026-11-29T00:00:00Z"));
    }

    private static int freePort() throws Exception {
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    @Test
    void savedPortsReadBack() {
        CotPorts.Port p = new CotPorts.Port(CotPorts.Direction.OUTPUT, CotPorts.Protocol.TCP, "10.0.0.5", 8087, false);
        assertThat(CotPorts.Port.parse(p.toString())).isEqualTo(p);
        assertThat(p.label()).isEqualTo("TCP out 10.0.0.5:8087");
        assertThatThrownBy(() -> new CotPorts.Port(CotPorts.Direction.OUTPUT, CotPorts.Protocol.UDP, "", 1, true))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anInputDeliversWhatArrivesAndSkipsOurOwn() throws Exception {
        LinkedBlockingQueue<String> got = new LinkedBlockingQueue<>();
        int port = freePort();
        try (CotPorts ports = new CotPorts("me", (e, source) -> got.add(e.uid() + "@" + source))) {
            ports.apply(List.of(new CotPorts.Port(CotPorts.Direction.INPUT, CotPorts.Protocol.UDP, "127.0.0.1", port,
                true)));
            assertThat(ports.problems()).isEmpty();
            try (DatagramSocket s = new DatagramSocket()) {
                for (String uid : new String[] {"me", "them"}) {
                    byte[] b = TakProtocol.encodeMesh(marker(uid), 1);
                    s.send(new DatagramPacket(b, b.length, InetAddress.getLoopbackAddress(), port));
                }
            }
            assertThat(got.poll(5, TimeUnit.SECONDS)).isEqualTo("them@udp:" + port);
        }
    }

    @Test
    void anOutputCopiesSentEvents() throws Exception {
        try (DatagramSocket listen = new DatagramSocket(0, InetAddress.getLoopbackAddress());
             CotPorts ports = new CotPorts("me", (e, source) -> { })) {
            listen.setSoTimeout(5000);
            ports.apply(List.of(new CotPorts.Port(CotPorts.Direction.OUTPUT, CotPorts.Protocol.UDP, "127.0.0.1",
                listen.getLocalPort(), true)));
            ports.send(marker("sent"));
            byte[] buf = new byte[65_535];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            listen.receive(p);
            assertThat(TakProtocol.decodeMesh(buf, p.getLength()).uid()).isEqualTo("sent");
        }
    }
}
