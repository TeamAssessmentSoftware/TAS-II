package sa.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.plugins.tiff.TIFFDirectory;
import javax.imageio.stream.ImageInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.app.globe.GeoTiff;
import sa.engine.Camera;
import sa.engine.CameraState;

class GeoTiffTest {

    @TempDir
    Path tmp;

    @Test
    void boundsSurroundTheSpotTheCameraLooksAt() {
        Camera cam = new Camera(CameraState.lookingDown(38.89, -77.03, 20_000), 800, 600);
        GeoTiff.Bounds b = GeoTiff.visible(cam).orElseThrow();
        assertThat(b.west()).isLessThan(-77.03);
        assertThat(b.east()).isGreaterThan(-77.03);
        assertThat(b.south()).isLessThan(38.89);
        assertThat(b.north()).isGreaterThan(38.89);
        assertThat(b.east() - b.west()).isLessThan(1);
    }

    @Test
    void resampleKeepsTheMiddleOfTheView() {
        Camera cam = new Camera(CameraState.lookingDown(10, 20, 50_000), 200, 200);
        BufferedImage view = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 200; y++) {
            for (int x = 0; x < 200; x++) {
                view.setRGB(x, y, x < 100 ? 0xFF0000 : 0x0000FF);
            }
        }
        GeoTiff.Bounds b = GeoTiff.visible(cam).orElseThrow();
        BufferedImage out = GeoTiff.resample(view, cam, b, 100, 100);
        assertThat(out.getRGB(20, 50) & 0xFFFFFF).isEqualTo(0xFF0000);
        assertThat(out.getRGB(80, 50) & 0xFFFFFF).isEqualTo(0x0000FF);
    }

    @Test
    void writesGeoKeysThatReadBack() throws Exception {
        BufferedImage img = new BufferedImage(40, 20, BufferedImage.TYPE_INT_ARGB);
        Path file = tmp.resolve("shot.tif");
        GeoTiff.write(img, new GeoTiff.Bounds(-78, 38, -76, 39), file);
        assertThat(Files.size(file)).isPositive();
        ImageReader reader = ImageIO.getImageReadersByFormatName("tiff").next();
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            reader.setInput(in);
            TIFFDirectory dir = TIFFDirectory.createFromMetadata(reader.getImageMetadata(0));
            double[] scale = dir.getTIFFField(33550).getAsDoubles();
            assertThat(scale[0]).isCloseTo(0.05, within(1e-12));
            assertThat(scale[1]).isCloseTo(0.05, within(1e-12));
            double[] tie = dir.getTIFFField(33922).getAsDoubles();
            assertThat(tie[3]).isEqualTo(-78);
            assertThat(tie[4]).isEqualTo(39);
            assertThat(dir.getTIFFField(34735).getAsChars()[15]).isEqualTo((char) 4326);
        } finally {
            reader.dispose();
        }
    }
}
