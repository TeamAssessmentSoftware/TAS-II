package sa.app.maps;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import sa.core.tiles.PmTiles;
import sa.core.tiles.VectorTile;

/** Country and state borders drawn as clear map tiles. */
public final class BorderOverlay implements TileServer.Source {

    /** Deepest zoom drawn, past which the globe stretches the tiles. */
    public static final int MAX_LEVEL = 14;

    private static final int COUNTRY = 2;
    private static final int STATES_FROM = 3;
    private static final int SIZE = 256;
    private static final int KEPT = 128;
    private static final Color CASING = new Color(0, 0, 0, 150);
    private static final Color COUNTRY_INK = new Color(0xFF, 0xE0, 0x7A, 235);
    private static final Color STATE_INK = new Color(0xFF, 0xFF, 0xFF, 230);

    private final PmTiles tiles;
    private final Map<String, List<VectorTile.Feature>> read = Collections.synchronizedMap(
        new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, List<VectorTile.Feature>> e) {
                return size() > KEPT;
            }
        });

    public BorderOverlay(PmTiles tiles) {
        this.tiles = tiles;
    }

    @Override
    public BufferedImage tile(int z, int x, int y) throws IOException {
        int up = Math.max(0, z - tiles.maxZoom());
        List<VectorTile.Feature> lines = lines(z - up, x >> up, y >> up);
        double scale = (double) SIZE * (1 << up);
        double left = (x & ((1 << up) - 1)) * (double) SIZE;
        double top = (y & ((1 << up) - 1)) * (double) SIZE;
        Path2D.Double countries = new Path2D.Double();
        Path2D.Double states = new Path2D.Double();
        for (VectorTile.Feature f : lines) {
            boolean country = f.number("level") == COUNTRY;
            if (!country && z < STATES_FROM) {
                continue;
            }
            for (double[] part : f.parts()) {
                add(country ? countries : states, part, scale, left, top);
            }
        }
        if (countries.getCurrentPoint() == null && states.getCurrentPoint() == null) {
            return TileServer.CLEAR;
        }
        BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        // Thinner far out, where small provinces crowd together.
        float thin = z < 6 ? 0.5f : 1f;
        draw(g, states, 5.5f * thin, CASING);
        draw(g, states, 2.8f * thin, STATE_INK);
        draw(g, countries, 7.5f, CASING);
        draw(g, countries, 4.2f, COUNTRY_INK);
        g.dispose();
        return img;
    }

    private List<VectorTile.Feature> lines(int z, int x, int y) throws IOException {
        String key = z + "/" + x + "/" + y;
        List<VectorTile.Feature> known = read.get(key);
        if (known == null) {
            byte[] raw = tiles.tile(z, x, y);
            known = raw == null ? List.of() : VectorTile.layer(raw, "borders");
            read.put(key, known);
        }
        return known;
    }

    // Adds the stretches of a line that come near the tile.
    private static void add(Path2D.Double path, double[] part, double scale, double left, double top) {
        boolean joined = false;
        for (int i = 2; i < part.length; i += 2) {
            double x0 = part[i - 2] * scale - left;
            double y0 = part[i - 1] * scale - top;
            double x1 = part[i] * scale - left;
            double y1 = part[i + 1] * scale - top;
            if (Math.max(x0, x1) < -8 || Math.min(x0, x1) > SIZE + 8 || Math.max(y0, y1) < -8
                || Math.min(y0, y1) > SIZE + 8) {
                joined = false;
                continue;
            }
            if (!joined) {
                path.moveTo(x0, y0);
            }
            path.lineTo(x1, y1);
            joined = true;
        }
    }

    private static void draw(Graphics2D g, Path2D.Double path, float width, Color ink) {
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(ink);
        g.draw(path);
    }
}
