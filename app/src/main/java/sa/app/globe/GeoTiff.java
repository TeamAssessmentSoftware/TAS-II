package sa.app.globe;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Optional;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.plugins.tiff.BaselineTIFFTagSet;
import javax.imageio.plugins.tiff.TIFFDirectory;
import javax.imageio.plugins.tiff.TIFFField;
import javax.imageio.plugins.tiff.TIFFTag;
import javax.imageio.stream.ImageOutputStream;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;

/** Turns a globe view into a north-up WGS 84 GeoTIFF. */
public final class GeoTiff {

    /** Geographic bounds in degrees. */
    public record Bounds(double west, double south, double east, double north) {
    }

    private static final int SAMPLES = 48;

    private GeoTiff() {
    }

    /** Area of the Earth the camera sees, or empty when no pixel hits the ground. */
    public static Optional<Bounds> visible(Camera cam) {
        GeoPoint center = cam.pickEllipsoid(cam.width() / 2.0, cam.height() / 2.0).orElse(null);
        double west = Double.POSITIVE_INFINITY;
        double east = Double.NEGATIVE_INFINITY;
        double south = Double.POSITIVE_INFINITY;
        double north = Double.NEGATIVE_INFINITY;
        boolean hit = false;
        for (int i = 0; i <= SAMPLES; i++) {
            for (int j = 0; j <= SAMPLES; j++) {
                Optional<GeoPoint> p = cam.pickEllipsoid(cam.width() * i / (double) SAMPLES,
                    cam.height() * j / (double) SAMPLES);
                if (p.isEmpty()) {
                    continue;
                }
                double lon = p.get().longitude();
                if (center != null) {
                    lon = unwrap(lon, center.longitude());
                }
                west = Math.min(west, lon);
                east = Math.max(east, lon);
                south = Math.min(south, p.get().latitude());
                north = Math.max(north, p.get().latitude());
                hit = true;
            }
        }
        if (!hit) {
            return Optional.empty();
        }
        if (east - west > 360) {
            west = -180;
            east = 180;
        }
        return Optional.of(new Bounds(west, Math.max(-90, south), east, Math.min(90, north)));
    }

    /** Resamples a view image onto an equal-angle grid over the bounds, leaving off-globe pixels clear. */
    public static BufferedImage resample(BufferedImage view, Camera cam, Bounds b, int width, int height) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        double sx = view.getWidth() / (double) cam.width();
        double sy = view.getHeight() / (double) cam.height();
        for (int y = 0; y < height; y++) {
            double lat = b.north() - (y + 0.5) * (b.north() - b.south()) / height;
            for (int x = 0; x < width; x++) {
                double lon = b.west() + (x + 0.5) * (b.east() - b.west()) / width;
                Optional<Point2D.Double> s = cam.project(GeoPoint.of(lat, wrap(lon)));
                if (s.isEmpty()) {
                    continue;
                }
                int px = (int) Math.floor(s.get().x * sx);
                int py = (int) Math.floor(s.get().y * sy);
                if (px >= 0 && py >= 0 && px < view.getWidth() && py < view.getHeight()) {
                    out.setRGB(x, y, 0xFF000000 | view.getRGB(px, py));
                }
            }
        }
        return out;
    }

    /** Writes an image covering the bounds as a GeoTIFF in WGS 84 latitude and longitude. */
    public static void write(BufferedImage img, Bounds b, Path file) throws IOException {
        Iterator<ImageWriter> it = ImageIO.getImageWritersByFormatName("tiff");
        if (!it.hasNext()) {
            throw new IOException("No TIFF writer in this Java runtime");
        }
        ImageWriter writer = it.next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            IIOMetadata meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img),
                writer.getDefaultWriteParam());
            TIFFDirectory dir = TIFFDirectory.createFromMetadata(meta);
            double scaleX = (b.east() - b.west()) / img.getWidth();
            double scaleY = (b.north() - b.south()) / img.getHeight();
            dir.addTIFFField(doubles(33550, "ModelPixelScale", scaleX, scaleY, 0));
            dir.addTIFFField(doubles(33922, "ModelTiepoint", 0, 0, 0, b.west(), b.north(), 0));
            char[] keys = {1, 1, 0, 3, 1024, 0, 1, 2, 1025, 0, 1, 1, 2048, 0, 1, 4326};
            TIFFTag keyTag = new TIFFTag("GeoKeyDirectory", 34735, 1 << TIFFTag.TIFF_SHORT);
            dir.addTIFFField(new TIFFField(keyTag, TIFFTag.TIFF_SHORT, keys.length, keys));
            dir.addTIFFField(new TIFFField(BaselineTIFFTagSet.getInstance().getTag(
                BaselineTIFFTagSet.TAG_SOFTWARE), TIFFTag.TIFF_ASCII, 1, new String[] {"TAS II"}));
            writer.write(new IIOImage(img, null, dir.getAsMetadata()));
        } finally {
            writer.dispose();
        }
    }

    private static TIFFField doubles(int number, String name, double... values) {
        TIFFTag tag = new TIFFTag(name, number, 1 << TIFFTag.TIFF_DOUBLE);
        return new TIFFField(tag, TIFFTag.TIFF_DOUBLE, values.length, values);
    }

    private static double unwrap(double lon, double around) {
        while (lon - around > 180) {
            lon -= 360;
        }
        while (lon - around < -180) {
            lon += 360;
        }
        return lon;
    }

    private static double wrap(double lon) {
        return ((lon + 180) % 360 + 360) % 360 - 180;
    }
}
