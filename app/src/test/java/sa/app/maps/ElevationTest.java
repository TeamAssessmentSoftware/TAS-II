package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

/** Tests Terrarium decoding and zoom choice. */
class ElevationTest {

    @Test
    void terrariumPixelsDecodeToMetres() {
        // Tilezen's Terrarium encoding.
        BufferedImage img = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, (128 << 16) | (0 << 8) | 0);
        img.setRGB(1, 0, (162 << 16) | (145 << 8) | 128);
        img.setRGB(2, 0, (111 << 16) | (152 << 8) | 0);
        float[] h = Elevation.decode(img);
        assertThat(h[0]).isEqualTo(0f);
        assertThat(h[1]).isEqualTo((162 * 256 + 145 + 0.5f) - 32768);
        assertThat(h[2]).isEqualTo((111 * 256 + 152) - 32768f);
    }

    @Test
    void coveringTilesSpanTheBox() {
        // Slippy-map tiles from Python's math module: (38.95, -77.10) is 292/391 and (38.80, -76.95) is 293/392.
        assertThat(Elevation.covering(-77.10, 38.80, -76.95, 38.95, 10))
            .containsExactlyInAnyOrder(new int[] {292, 391}, new int[] {292, 392}, new int[] {293, 391},
                new int[] {293, 392});
        assertThat(Elevation.covering(-180, -90, 180, 90, 0)).containsExactly(new int[] {0, 0});
    }

    @Test
    void finerTilesCloserIn() {
        assertThat(Elevation.zoomFor(3_000)).isEqualTo(13);
        assertThat(Elevation.zoomFor(40_000)).isEqualTo(10);
        assertThat(Elevation.zoomFor(20_000_000)).isEqualTo(4);
    }
}
