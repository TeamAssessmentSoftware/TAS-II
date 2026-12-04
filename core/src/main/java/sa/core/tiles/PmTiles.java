package sa.core.tiles;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

/** Reads tiles from a PMTiles version 3 archive held in memory. */
public final class PmTiles {

    private static final int HEADER = 127;
    private static final int GZIP = 2;
    private static final int MAX_DEPTH = 4;

    private record Directory(long[] ids, long[] runs, long[] lengths, long[] offsets) {
    }

    private final byte[] data;
    private final long leafOffset;
    private final long tileOffset;
    private final int internalCompression;
    private final int tileCompression;
    private final int maxZoom;
    private final Directory root;
    private final Map<Long, Directory> leaves = new ConcurrentHashMap<>();

    public PmTiles(byte[] archive) throws IOException {
        data = archive;
        if (data.length < HEADER || data[0] != 'P' || data[1] != 'M' || data[7] != 3) {
            throw new IOException("Not a PMTiles version 3 archive");
        }
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        leafOffset = b.getLong(40);
        tileOffset = b.getLong(56);
        internalCompression = data[97];
        tileCompression = data[98];
        maxZoom = data[101];
        root = directory(slice(b.getLong(8), b.getLong(16)));
    }

    public int maxZoom() {
        return maxZoom;
    }

    /** The tile's bytes without compression, or null when the archive has no such tile. */
    public byte[] tile(int z, int x, int y) throws IOException {
        long id = tileId(z, x, y);
        Directory dir = root;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            int i = java.util.Arrays.binarySearch(dir.ids, id);
            i = i < 0 ? -i - 2 : i;
            if (i < 0) {
                return null;
            }
            if (dir.runs[i] > 0) {
                return id - dir.ids[i] < dir.runs[i]
                    ? unpack(slice(tileOffset + dir.offsets[i], dir.lengths[i]), tileCompression) : null;
            }
            long at = dir.offsets[i];
            Directory leaf = leaves.get(at);
            if (leaf == null) {
                leaf = directory(slice(leafOffset + at, dir.lengths[i]));
                leaves.put(at, leaf);
            }
            dir = leaf;
        }
        return null;
    }

    /** Position of a tile along the archive's Hilbert curve. */
    static long tileId(int z, int x, int y) {
        long id = ((1L << (2 * z)) - 1) / 3;
        for (int s = (1 << z) >> 1; s > 0; s >>= 1) {
            int rx = (x & s) > 0 ? 1 : 0;
            int ry = (y & s) > 0 ? 1 : 0;
            id += (long) s * s * ((3 * rx) ^ ry);
            if (ry == 0) {
                if (rx == 1) {
                    x = s - 1 - x;
                    y = s - 1 - y;
                }
                int t = x;
                x = y;
                y = t;
            }
        }
        return id;
    }

    private Directory directory(byte[] packed) throws IOException {
        ProtoReader in = new ProtoReader(unpack(packed, internalCompression));
        int n = (int) in.varint();
        if (n < 0 || n > packed.length * 1024L) {
            throw new IOException("Broken PMTiles directory");
        }
        long[] ids = new long[n];
        long[] runs = new long[n];
        long[] lengths = new long[n];
        long[] offsets = new long[n];
        long last = 0;
        for (int i = 0; i < n; i++) {
            last += in.varint();
            ids[i] = last;
        }
        for (int i = 0; i < n; i++) {
            runs[i] = in.varint();
        }
        for (int i = 0; i < n; i++) {
            lengths[i] = in.varint();
        }
        for (int i = 0; i < n; i++) {
            long v = in.varint();
            offsets[i] = v == 0 && i > 0 ? offsets[i - 1] + lengths[i - 1] : v - 1;
        }
        return new Directory(ids, runs, lengths, offsets);
    }

    private byte[] slice(long offset, long length) throws IOException {
        if (offset < 0 || length < 0 || offset > data.length - length) {
            throw new IOException("The PMTiles archive is cut short");
        }
        return java.util.Arrays.copyOfRange(data, (int) offset, (int) (offset + length));
    }

    private static byte[] unpack(byte[] packed, int compression) throws IOException {
        if (compression != GZIP) {
            return packed;
        }
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(packed))) {
            return in.readAllBytes();
        }
    }
}
