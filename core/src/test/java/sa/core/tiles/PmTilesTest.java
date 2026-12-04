package sa.core.tiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

class PmTilesTest {

    private static byte[] field(int number, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(number << 3 | 2);
        out.write(body.length);
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }

    // One "names" layer with a point in the middle named Town and sized 7.
    private static byte[] townTile() {
        byte[] geometry = {9, (byte) 0x80, 0x20, (byte) 0x80, 0x20};
        byte[] feature = join(field(2, new byte[] {0, 0, 1, 1}), new byte[] {3 << 3, 1}, field(4, geometry));
        return field(3, join(field(1, "names".getBytes()), field(2, feature), field(3, "n".getBytes()),
            field(3, "s".getBytes()), field(4, field(1, "Town".getBytes())), field(4, new byte[] {5 << 3, 7})));
    }

    private static byte[] archive(byte[] tile) {
        byte[] directory = {1, 0, 1, (byte) tile.length, 1};
        ByteBuffer b = ByteBuffer.allocate(127 + directory.length + tile.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put("PMTiles".getBytes()).put((byte) 3);
        b.putLong(8, 127).putLong(16, directory.length).putLong(56, 127 + directory.length).putLong(64, tile.length);
        b.put(97, (byte) 1).put(98, (byte) 1).put(101, (byte) 0);
        b.position(127);
        return b.put(directory).put(tile).array();
    }

    @Test
    void tilesFollowTheHilbertCurve() {
        assertThat(PmTiles.tileId(0, 0, 0)).isZero();
        assertThat(List.of(PmTiles.tileId(1, 0, 0), PmTiles.tileId(1, 0, 1), PmTiles.tileId(1, 1, 1),
            PmTiles.tileId(1, 1, 0))).containsExactly(1L, 2L, 3L, 4L);
        assertThat(PmTiles.tileId(2, 0, 0)).isEqualTo(5);
        assertThat(PmTiles.tileId(12, 3423, 1763)).isEqualTo(19078479);
    }

    @Test
    void aTileAndItsFeaturesRead() throws IOException {
        PmTiles tiles = new PmTiles(archive(townTile()));
        assertThat(tiles.tile(1, 0, 0)).isNull();
        List<VectorTile.Feature> names = VectorTile.layer(tiles.tile(0, 0, 0), "names");
        assertThat(names).hasSize(1);
        assertThat(names.get(0).text("n")).isEqualTo("Town");
        assertThat(names.get(0).number("s")).isEqualTo(7);
        assertThat(names.get(0).parts().get(0)).containsExactly(0.5, 0.5);
        assertThat(VectorTile.layer(tiles.tile(0, 0, 0), "borders")).isEmpty();
    }

    @Test
    void brokenArchivesAreRefused() {
        assertThatThrownBy(() -> new PmTiles(new byte[200])).isInstanceOf(IOException.class);
        byte[] cut = java.util.Arrays.copyOf(archive(townTile()), 129);
        assertThatThrownBy(() -> new PmTiles(cut)).isInstanceOf(IOException.class);
    }
}
