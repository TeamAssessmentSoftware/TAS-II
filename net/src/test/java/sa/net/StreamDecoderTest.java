package sa.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import sa.core.cot.CotEvent;
import sa.core.cot.CotFormatException;
import sa.core.cot.CotXml;
import sa.core.cot.TakProtocol;
import sa.core.cot.XmlElement;

class StreamDecoderTest {

    private static CotEvent event(String uid, String type, XmlElement detail) {
        Instant t = Instant.parse("2026-11-27T12:00:00Z");
        return new CotEvent(uid, type, "m-g", t, t, t.plusSeconds(60), 47.5, -122.3, 10, 5, 5, detail, null, null, null);
    }

    private static CotEvent sa(String uid) {
        return event(uid, "a-f-G-U-C", new XmlElement("detail", Map.of(),
            List.of(XmlElement.of("contact", Map.of("callsign", uid))), ""));
    }

    private static CotEvent control(String type, String element, Map<String, String> attrs) {
        return event("protouid", type, new XmlElement("detail", Map.of(),
            List.of(new XmlElement("TakControl", Map.of(), List.of(XmlElement.of(element, attrs)), "")), ""));
    }

    @Test
    void xmlSplitsWhateverTheChunking() {
        String stream = CotXml.write(sa("A")) + CotXml.write(sa("B")) + CotXml.write(sa("C"));
        byte[] bytes = stream.getBytes(StandardCharsets.UTF_8);
        for (int chunk : new int[] {1, 7, 64, bytes.length}) {
            StreamDecoder d = new StreamDecoder();
            List<String> uids = new ArrayList<>();
            for (int i = 0; i < bytes.length; i += chunk) {
                d.feed(bytes, i, Math.min(chunk, bytes.length - i)).forEach(e -> uids.add(e.uid()));
            }
            assertThat(uids).as("chunk %d", chunk).containsExactly("A", "B", "C");
        }
    }

    @Test
    void switchesToProtobufInTheSameRead() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(CotXml.write(control("t-x-takp-r", "TakResponse", Map.of("status", "true")))
            .getBytes(StandardCharsets.UTF_8));
        out.writeBytes(TakProtocol.encodeStreamFrame(sa("P1")));
        out.writeBytes(TakProtocol.encodeStreamFrame(sa("P2")));
        byte[] all = out.toByteArray();

        StreamDecoder d = new StreamDecoder();
        d.expectResponse();
        List<CotEvent> got = d.feed(all, 0, all.length - 3);
        got.addAll(d.feed(all, all.length - 3, 3));
        assertThat(d.isProtobuf()).isTrue();
        assertThat(got).extracting(CotEvent::uid).containsExactly("protouid", "P1", "P2");
    }

    @Test
    void refusedResponseStaysXml() {
        StreamDecoder d = new StreamDecoder();
        d.expectResponse();
        byte[] r = (CotXml.write(control("t-x-takp-r", "TakResponse", Map.of("status", "false")))
            + CotXml.write(sa("X"))).getBytes(StandardCharsets.UTF_8);
        assertThat(d.feed(r, 0, r.length)).extracting(CotEvent::uid).containsExactly("protouid", "X");
        assertThat(d.isProtobuf()).isFalse();
    }

    @Test
    void endlessJunkIsCutOff() {
        StreamDecoder d = new StreamDecoder();
        byte[] junk = new byte[1024 * 1024];
        assertThatThrownBy(() -> {
            for (int i = 0; i < 10; i++) {
                d.feed(junk, 0, junk.length);
            }
        }).isInstanceOf(CotFormatException.class);
    }

    @Test
    void negotiatesWithAServer() throws Exception {
        CountDownLatch gotEvent = new CountDownLatch(1);
        CountDownLatch gotOurSa = new CountDownLatch(1);
        List<String> received = new CopyOnWriteArrayList<>();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread fake = new Thread(() -> serve(server, gotOurSa));
            fake.setDaemon(true);
            fake.start();

            TakServerConnection.Config cfg = new TakServerConnection.Config("test", "127.0.0.1", server.getLocalPort(),
                false, null, null, null, null);
            try (TakServerConnection c = new TakServerConnection(cfg, "ME", (e, src) -> {
                received.add(e.uid());
                gotEvent.countDown();
            })) {
                c.start();
                assertThat(gotEvent.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(c.usesProtobuf()).isTrue();
                c.send(sa("ME"));
                assertThat(gotOurSa.await(10, TimeUnit.SECONDS)).as("server got our SA as protobuf").isTrue();
            }
        }
        assertThat(received).contains("SERVER-SIDE");
    }

    // speaks just enough of the server side of the TAK protocol negotiation
    private static void serve(ServerSocket server, CountDownLatch gotOurSa) {
        try (Socket s = server.accept()) {
            OutputStream out = s.getOutputStream();
            InputStream in = s.getInputStream();
            out.write(CotXml.write(control("t-x-takp-v", "TakProtocolSupport", Map.of("version", "1")))
                .getBytes(StandardCharsets.UTF_8));
            out.flush();
            StreamDecoder d = new StreamDecoder();
            byte[] buf = new byte[8192];
            boolean switched = false;
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (!switched) {
                    for (CotEvent e : d.feed(buf, 0, n)) {
                        if (e.type().equals("t-x-takp-q")) {
                            out.write(CotXml.write(control("t-x-takp-r", "TakResponse", Map.of("status", "true")))
                                .getBytes(StandardCharsets.UTF_8));
                            out.write(TakProtocol.encodeStreamFrame(sa("SERVER-SIDE")));
                            out.flush();
                            switched = true;
                        }
                    }
                } else if ((buf[0] & 0xff) == TakProtocol.MAGIC) {
                    gotOurSa.countDown();
                }
            }
        } catch (IOException ignored) {
            // client closed
        }
    }
}
