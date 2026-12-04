package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.geo.GeoPoint;

/** Checks where overlay tiles put a picture's blocks against OpenCV's transform and GDAL's Web Mercator. */
class ImageOverlaysTest {

    private static final Path DIR = Path.of("src/test/resources/overlay");

    // The color with alpha of the tile pixel over a point at a zoom level, or 0 where no tile is made.
    private static int tilePixel(TileServer.Source s, int z, double lat, double lon) throws IOException {
        double n = 1 << z;
        double fx = (lon + 180) / 360 * n;
        double r = Math.toRadians(lat);
        double fy = (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n;
        int x = (int) Math.floor(fx);
        int y = (int) Math.floor(fy);
        BufferedImage tile = s.tile(z, x, y);
        return tile == null ? 0 : tile.getRGB((int) ((fx - x) * 256), (int) ((fy - y) * 256));
    }

    @Test
    void blocksLandWhereOpenCvPutsThem() throws IOException {
        JsonObject v = JsonParser.parseString(Files.readString(DIR.resolve("overlay.json"))).getAsJsonObject();
        List<GeoPoint> corners = new ArrayList<>();
        for (JsonElement c : v.getAsJsonArray("corners")) {
            corners.add(GeoPoint.of(c.getAsJsonArray().get(0).getAsDouble(), c.getAsJsonArray().get(1).getAsDouble()));
        }
        Path picture = DIR.resolve(v.get("picture").getAsString());
        ImageOverlays.Overlay o = new ImageOverlays.Overlay(picture, ImageOverlays.read(picture), corners);
        TileServer.Source source = ImageOverlays.source(o);
        assertThat(v.getAsJsonArray("samples")).hasSize(48);
        for (JsonElement el : v.getAsJsonArray("samples")) {
            JsonObject s = el.getAsJsonObject();
            var rgb = s.getAsJsonArray("rgb");
            int want = rgb.get(0).getAsInt() << 16 | rgb.get(1).getAsInt() << 8 | rgb.get(2).getAsInt();
            for (int z : new int[] {14, 16, 18}) {
                int got = tilePixel(source, z, s.get("lat").getAsDouble(), s.get("lon").getAsDouble());
                assertThat(got >>> 24).as("zoom " + z + " " + s).isEqualTo(255);
                assertThat(got & 0xFFFFFF).as("zoom " + z + " " + s).isEqualTo(want);
            }
        }
        assertThat(tilePixel(source, 16, 38.91, -77.045)).as("north of the picture").isZero();
        assertThat(tilePixel(source, 16, 38.893, -77.06)).as("west of the picture").isZero();
    }

    @Test
    void zoomedOutDetailAveragesInsteadOfSparkling() throws IOException {
        BufferedImage checker = new BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 512; y++) {
            for (int x = 0; x < 512; x++) {
                checker.setRGB(x, y, (x + y) % 2 == 0 ? 0xFFFFFF : 0);
            }
        }
        GeoPoint center = GeoPoint.of(38.9, -77.04);
        TileServer.Source source = ImageOverlays.source(new ImageOverlays.Overlay(Path.of("checker.png"), checker,
            ImageOverlays.rectangle(center, 2000, 2000)));
        for (double[] at : new double[][] {{0, 0}, {0.004, 0.004}, {-0.005, 0.006}, {0.006, -0.007}}) {
            int got = tilePixel(source, 11, center.latitude() + at[0], center.longitude() + at[1]);
            assertThat(got >>> 24).as("alpha at " + at[0] + ", " + at[1]).isEqualTo(255);
            for (int shift = 0; shift <= 16; shift += 8) {
                assertThat((got >>> shift) & 255).as("half black and half white is mid gray").isBetween(126, 130);
            }
        }
    }

    @Test
    void cornersThatFoldThePictureAreRefused() {
        List<GeoPoint> r = ImageOverlays.rectangle(GeoPoint.of(38.9, -77.04), 1200, 800);
        assertThat(ImageOverlays.convex(r)).isTrue();
        assertThat(ImageOverlays.convex(ImageOverlays.turned(r, 75))).isTrue();
        assertThat(ImageOverlays.convex(List.of(r.get(0), r.get(2), r.get(1), r.get(3)))).as("crossed").isFalse();
        GeoPoint between = GeoPoint.of(r.get(0).latitude(), (r.get(0).longitude() + r.get(1).longitude()) / 2);
        assertThat(ImageOverlays.convex(List.of(r.get(0), between, r.get(1), r.get(3)))).as("in a line").isFalse();
        assertThat(ImageOverlays.convex(List.of(r.get(0), r.get(0), r.get(2), r.get(3)))).as("on top").isFalse();
    }

    @Test
    void aPictureAcrossTheDateLineDrawsOnBothSides() throws IOException {
        BufferedImage red = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                red.setRGB(x, y, 0xD02020);
            }
        }
        List<GeoPoint> corners = ImageOverlays.rectangle(GeoPoint.of(-17.0, 180.0), 2000, 2000);
        TileServer.Source source = ImageOverlays.source(new ImageOverlays.Overlay(Path.of("red.png"), red, corners));
        assertThat(tilePixel(source, 14, -17.0, 179.995)).as("west of the line").isEqualTo(0xFFD02020);
        assertThat(tilePixel(source, 14, -17.0, -179.995)).as("east of the line").isEqualTo(0xFFD02020);
        assertThat(tilePixel(source, 14, -17.0, 179.9)).as("past the picture").isZero();
    }

    @Test
    void turningAllTheWayRoundComesBack() {
        List<GeoPoint> start = ImageOverlays.rectangle(GeoPoint.of(38.9, -77.04), 1200, 800);
        List<GeoPoint> back = start;
        for (int i = 0; i < 4; i++) {
            back = ImageOverlays.turned(back, 90);
        }
        for (int i = 0; i < 4; i++) {
            assertThat(back.get(i).latitude()).isCloseTo(start.get(i).latitude(), within(1e-9));
            assertThat(back.get(i).longitude()).isCloseTo(start.get(i).longitude(), within(1e-9));
        }
        List<GeoPoint> quarter = ImageOverlays.turned(start, 90);
        assertThat(quarter.get(0).latitude()).as("a clockwise quarter turn moves the top left corner up and right")
            .isGreaterThan(start.get(0).latitude());
        assertThat(quarter.get(0).longitude()).isGreaterThan(start.get(0).longitude());
    }
}
