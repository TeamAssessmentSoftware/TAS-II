package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

/** The Terrarium decoding and the zoom choice the readout relies on. */
class ElevationTest {

    @Test
    void terrariumPixelsDecodeToMetres() {
        // Tilezen's documented encoding: (red * 256 + green + blue / 256) - 32768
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
    void finerTilesCloserIn() {
        assertThat(Elevation.zoomFor(3_000)).isEqualTo(13);
        assertThat(Elevation.zoomFor(40_000)).isEqualTo(10);
        assertThat(Elevation.zoomFor(20_000_000)).isEqualTo(4);
    }
}
