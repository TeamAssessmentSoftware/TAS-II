package sa.net;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import sa.core.cot.CotEvent;
import sa.core.cot.CotFormatException;
import sa.core.cot.CotXml;
import sa.core.cot.TakProtocol;

/**
 * Splits a TAK server stream into events. XML mode cuts after each {@code </event>}; protobuf
 * mode reads {@code 0xbf <varint length> <payload>} frames. Bytes may arrive in any chunking.
 */
final class StreamDecoder {

    static final int MAX_MESSAGE = 8 * 1024 * 1024;
    private static final byte[] END = "</event>".getBytes(StandardCharsets.US_ASCII);

    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private boolean protobuf;
    private boolean awaitingResponse;
    private int rejected;

    /** Call after sending t-x-takp-q: an accepting t-x-takp-r switches the stream to protobuf. */
    void expectResponse() {
        awaitingResponse = true;
    }

    /** For a direct link that opened with TAK Protocol's 0xBF: no negotiation happens there. */
    void protobufFromStart() {
        protobuf = true;
    }

    boolean isProtobuf() {
        return protobuf;
    }

    int rejectedCount() {
        return rejected;
    }

    /** Feeds bytes and returns every complete event they finish. */
    List<CotEvent> feed(byte[] data, int off, int len) {
        pending.write(data, off, len);
        List<CotEvent> out = new ArrayList<>();
        byte[] buf = pending.toByteArray();
        int consumed = 0;
        boolean wasProtobuf;
        do {
            wasProtobuf = protobuf;
            consumed = protobuf ? readFrames(buf, consumed, out) : readXml(buf, consumed, out);
            // the response that switches modes can share a read with the first frames
        } while (protobuf != wasProtobuf);
        pending.reset();
        pending.write(buf, consumed, buf.length - consumed);
        if (pending.size() > MAX_MESSAGE) {
            throw new CotFormatException("server sent more than " + MAX_MESSAGE + " bytes without a complete event");
        }
        return out;
    }

    private int readXml(byte[] buf, int from, List<CotEvent> out) {
        int start = from;
        int at;
        while (!protobuf && (at = indexOf(buf, END, start)) >= 0) {
            int end = at + END.length;
            String xml = new String(buf, start, end - start, StandardCharsets.UTF_8);
            try {
                CotEvent e = CotXml.parse(xml.strip());
                out.add(e);
                if (awaitingResponse && "t-x-takp-r".equals(e.type())) {
                    awaitingResponse = false;
                    boolean accepted = e.detailChild("TakControl")
                        .flatMap(c -> c.child("TakResponse"))
                        .map(r -> "true".equalsIgnoreCase(r.attr("status")))
                        .orElse(false);
                    if (accepted) {
                        protobuf = true;
                        return end;
                    }
                }
            } catch (CotFormatException ex) {
                rejected++;
            }
            start = end;
        }
        return start;
    }

    private int readFrames(byte[] buf, int from, List<CotEvent> out) {
        int pos = from;
        while (pos < buf.length) {
            if ((buf[pos] & 0xff) != TakProtocol.MAGIC) {
                throw new CotFormatException("lost protobuf framing at byte " + pos);
            }
            long len = 0;
            int shift = 0;
            int p = pos + 1;
            boolean complete = false;
            while (p < buf.length && shift < 35) {
                int b = buf[p++] & 0xff;
                len |= (long) (b & 0x7f) << shift;
                shift += 7;
                if ((b & 0x80) == 0) {
                    complete = true;
                    break;
                }
            }
            if (!complete) {
                if (shift >= 35) {
                    throw new CotFormatException("bad frame length");
                }
                return pos;
            }
            if (len > MAX_MESSAGE) {
                throw new CotFormatException("frame of " + len + " bytes is too large");
            }
            if (p + len > buf.length) {
                return pos;
            }
            try {
                out.add(TakProtocol.decodePayload(buf, p, p + (int) len));
            } catch (CotFormatException ex) {
                rejected++;
            }
            pos = p + (int) len;
        }
        return pos;
    }

    private static int indexOf(byte[] hay, byte[] needle, int from) {
        outer:
        for (int i = from; i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
