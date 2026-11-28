package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

/**
 * Reads a built tile back by the published quantized-mesh layout and checks every vertex against the heights
 * it was built from. The quantized-mesh-tile Python library decoded a tile over Mount Rainier the same way.
 */
class QuantizedMeshTest {

    private static final double WEST = -121.9;
    private static final double SOUTH = 46.7;
    private static final double SIZE = 0.35;

    // a smooth hill, so every vertex has a different height
    private static double hill(double lat, double lon) {
        return 300 + 4000 * Math.exp(-(Math.pow(lat - 46.85, 2) + Math.pow(lon + 121.76, 2)) / 0.01);
    }

    @Test
    void verticesHoldTheHeightsTheyWereBuiltFrom() {
        int n = 17;
        ByteBuffer b = ByteBuffer.wrap(QuantizedMesh.encode(WEST, SOUTH, WEST + SIZE, SOUTH + SIZE, n,
            QuantizedMeshTest::hill)).order(ByteOrder.LITTLE_ENDIAN);
        b.position(24);
        float min = b.getFloat();
        float max = b.getFloat();
        b.position(88);
        int count = b.getInt();
        assertThat(count).isEqualTo(n * n);
        int[][] arrays = new int[3][count];
        for (int[] a : arrays) {
            int value = 0;
            for (int k = 0; k < count; k++) {
                int zz = b.getShort() & 0xFFFF;
                value += (zz >> 1) ^ -(zz & 1);
                a[k] = value;
            }
        }
        for (int k = 0; k < count; k++) {
            double lon = WEST + SIZE * arrays[0][k] / 32767.0;
            double lat = SOUTH + SIZE * arrays[1][k] / 32767.0;
            double h = min + (max - min) * arrays[2][k] / 32767.0;
            // quantizing to 15 bits over a 4 km range leaves about 0.12 m
            assertThat(h).as("vertex %d", k).isCloseTo(hill(lat, lon), within(0.5));
        }
        int triangles = b.getInt();
        assertThat(triangles).isEqualTo((n - 1) * (n - 1) * 2);
        int highest = 0;
        for (int k = 0; k < triangles * 3; k++) {
            int index = highest - (b.getShort() & 0xFFFF);
            assertThat(index).isBetween(0, count - 1);
            if (index == highest) {
                highest++;
            }
        }
        assertThat(highest).isEqualTo(count);
        for (int edge = 0; edge < 4; edge++) {
            int len = b.getInt();
            assertThat(len).isEqualTo(n);
            for (int k = 0; k < len; k++) {
                assertThat(b.getShort() & 0xFFFF).isLessThan(count);
            }
        }
        assertThat(b.remaining()).isZero();
    }
}
