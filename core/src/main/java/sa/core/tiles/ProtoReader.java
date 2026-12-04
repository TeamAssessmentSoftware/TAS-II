package sa.core.tiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Reads protocol buffer fields from bytes. */
final class ProtoReader {

    private final byte[] data;
    private int at;
    private final int end;

    ProtoReader(byte[] data) {
        this(data, 0, data.length);
    }

    private ProtoReader(byte[] data, int from, int to) {
        this.data = data;
        this.at = from;
        this.end = to;
    }

    boolean more() {
        return at < end;
    }

    long varint() throws IOException {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (at >= end) {
                throw new IOException("The data is cut short");
            }
            byte b = data[at++];
            v |= (long) (b & 0x7F) << shift;
            if (b >= 0) {
                return v;
            }
        }
        throw new IOException("The data has a broken number");
    }

    /** The bytes of a length-delimited field. */
    ProtoReader message() throws IOException {
        long n = varint();
        if (n < 0 || n > end - at) {
            throw new IOException("The data is cut short");
        }
        ProtoReader r = new ProtoReader(data, at, at + (int) n);
        at += (int) n;
        return r;
    }

    String text() throws IOException {
        ProtoReader r = message();
        return new String(data, r.at, r.end - r.at, StandardCharsets.UTF_8);
    }

    long fixed(int bytes) throws IOException {
        if (bytes > end - at) {
            throw new IOException("The data is cut short");
        }
        long v = 0;
        for (int i = 0; i < bytes; i++) {
            v |= (data[at++] & 0xFFL) << (8 * i);
        }
        return v;
    }

    void skip(int wire) throws IOException {
        switch (wire) {
            case 0 -> varint();
            case 1 -> fixed(8);
            case 2 -> message();
            case 5 -> fixed(4);
            default -> throw new IOException("The data has an unknown field type");
        }
    }
}
