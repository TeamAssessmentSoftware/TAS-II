package sa.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Renders real tiles through the whole stack: EGL or CGL or WGL, Cesium Native, the GL renderer and
 * readback. Needs the native library and the network, so it runs only with -Dsa.it=true.
 */
class GlobeEngineIT {

    private static int pixelAt(BufferedImage img, Camera cam, double lat, double lon) {
        java.awt.geom.Point2D.Double p = cam.project(sa.core.geo.GeoPoint.of(lat, lon)).orElseThrow();
        return img.getRGB((int) p.x, (int) p.y) & 0xFFFFFF;
    }

    private static int red(int rgb) {
        return (rgb >> 16) & 0xFF;
    }

    private static int blue(int rgb) {
        return rgb & 0xFF;
    }

    @Test
    void rendersImageryOnTheGlobe() throws Exception {
        assumeTrue(Boolean.getBoolean("sa.it"), "integration tests are off; pass -Dsa.it=true");
        Path out = Path.of(System.getProperty("sa.it.out", "build/it"));
        Files.createDirectories(out);
        try (GlobeEngine engine = GlobeEngine.start(out.resolve("cache.sqlite"), "TAS-II-test/0")) {
            System.out.println("renderer: " + engine.rendererInfo());
            engine.addImagery(new ImagerySource.UrlTemplate("Esri World Imagery",
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
                Map.of(), 0, 19, 256, false, "Esri", 0));
            GlobeView view = engine.createView(CameraState.lookingDown(20, 0, 15_000_000));
            view.resize(800, 600);
            AtomicReference<Frame> last = new AtomicReference<>();
            CountDownLatch settled = new CountDownLatch(1);
            view.addFrameListener(f -> {
                last.set(f);
                if (!f.loading() && f.number() > 3) {
                    settled.countDown();
                }
            });
            view.requestFrame();
            boolean done = settled.await(90, TimeUnit.SECONDS);
            Frame f = last.get();
            assertThat(f).as("no frame arrived").isNotNull();
            BufferedImage copy = new BufferedImage(f.image().getWidth(), f.image().getHeight(), BufferedImage.TYPE_INT_RGB);
            copy.getGraphics().drawImage(f.image(), 0, 0, null);
            ImageIO.write(copy, "png", out.resolve("globe-whole.png").toFile());
            assertThat(done).as("tiles still loading after 90 s").isTrue();

            // the globe is centred, so the middle pixel is imagery and the corner is space
            int centre = copy.getRGB(400, 300) & 0xFFFFFF;
            int corner = copy.getRGB(5, 5) & 0xFFFFFF;
            assertThat(centre).isNotEqualTo(corner);
            assertThat(corner).isEqualTo(0x0B0D11);

            // orientation: the Sahara must be sand and the mid Atlantic water, wherever the camera puts them
            int sahara = pixelAt(copy, f.camera(), 23, 10);
            int atlantic = pixelAt(copy, f.camera(), 5, -30);
            assertThat(red(sahara)).as("Sahara pixel %06X", sahara).isGreaterThan(blue(sahara) + 40);
            assertThat(blue(atlantic)).as("Atlantic pixel %06X", atlantic).isGreaterThan(red(atlantic) + 20);
        }
    }
}
