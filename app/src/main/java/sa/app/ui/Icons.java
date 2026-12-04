package sa.app.ui;

import com.formdev.flatlaf.extras.FlatSVGIcon;
import java.awt.Color;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.Icon;

/** Material Symbols icons from resources, tinted to the theme. */
public final class Icons {

    private static final Map<String, FlatSVGIcon> CACHE = new ConcurrentHashMap<>();

    private Icons() {
    }

    public static Icon get(String name, int size) {
        return get(name, size, Theme.palette().icon());
    }

    public static Icon get(String name, int size, Color color) {
        String key = name + "/" + size + "/" + color.getRGB();
        return CACHE.computeIfAbsent(key, k -> {
            FlatSVGIcon icon = new FlatSVGIcon("sa/app/icons/" + name + ".svg", size, size);
            icon.setColorFilter(new FlatSVGIcon.ColorFilter(c -> color));
            return icon;
        });
    }

    public static void clear() {
        CACHE.clear();
    }

    /** A full-color picture from the icons folder, fitted into a box and kept sharp on scaled screens. */
    public static Icon picture(String name, int width, int height) {
        java.awt.image.BufferedImage source;
        try (java.io.InputStream in = Icons.class.getResourceAsStream("/sa/app/icons/" + name + ".png")) {
            source = in == null ? null : javax.imageio.ImageIO.read(in);
        } catch (java.io.IOException e) {
            source = null;
        }
        if (source == null) {
            return get("image", Math.min(width, height));
        }
        return new Picture(source, width, height);
    }

    // Draws a picture shrunk to the screen's own pixel size, so a large source stays crisp instead of aliased.
    private static final class Picture implements Icon {
        private final java.awt.image.BufferedImage source;
        private final int width;
        private final int height;
        private final Map<Integer, java.awt.image.BufferedImage> scaled = new ConcurrentHashMap<>();

        Picture(java.awt.image.BufferedImage source, int width, int height) {
            this.source = source;
            this.width = width;
            this.height = height;
        }

        @Override
        public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            double fit = Math.min(width / (double) source.getWidth(), height / (double) source.getHeight());
            double w = source.getWidth() * fit;
            double h = source.getHeight() * fit;
            double deviceScale = Math.max(1, g2.getTransform().getScaleX());
            int deviceWidth = (int) Math.round(w * deviceScale);
            java.awt.image.BufferedImage img = scaled.computeIfAbsent(deviceWidth, this::shrink);
            g2.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(img, (int) Math.round(x + (width - w) / 2), (int) Math.round(y + (height - h) / 2),
                (int) Math.round(w), (int) Math.round(h), null);
            g2.dispose();
        }

        // Halves the source until close to the target width, then makes one last smooth step.
        private java.awt.image.BufferedImage shrink(int targetWidth) {
            java.awt.image.BufferedImage img = source;
            int targetHeight = Math.max(1, (int) Math.round(source.getHeight() * targetWidth / (double) source.getWidth()));
            while (img.getWidth() / 2 >= targetWidth) {
                img = resize(img, img.getWidth() / 2, Math.max(1, img.getHeight() / 2));
            }
            return resize(img, Math.max(1, targetWidth), targetHeight);
        }

        private static java.awt.image.BufferedImage resize(java.awt.image.BufferedImage img, int w, int h) {
            java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = out.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(img, 0, 0, w, h, null);
            g.dispose();
            return out;
        }

        @Override
        public int getIconWidth() {
            return width;
        }

        @Override
        public int getIconHeight() {
            return height;
        }
    }
}
