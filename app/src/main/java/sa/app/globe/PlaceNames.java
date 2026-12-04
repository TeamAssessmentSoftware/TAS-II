package sa.app.globe;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.maps.MapData;
import sa.app.maps.TileServer;
import sa.app.ui.Theme;
import sa.core.geo.GeoPoint;
import sa.core.tiles.PmTiles;
import sa.core.tiles.VectorTile;
import sa.engine.Camera;

/** Country, state and city names drawn over one globe. */
final class PlaceNames {

    private static final Logger LOG = LoggerFactory.getLogger(PlaceNames.class);
    private static final int CITY = 0;
    private static final int COUNTRY = 2;
    private static final int MAX_NAMES = 140;
    private static final int MAX_TRIES = 900;
    private static final double PEOPLE_PER_METER = 150;
    private static final double COUNTRY_FROM_PX = 42;
    private static final double STATE_FROM_PX = 70;
    private static final double REGION_UP_TO_PX = 2400;
    private static final int KEPT_TILES = 256;
    private static final int KEPT_LABELS = 800;
    private static final int PAD = 4;
    private static final double EARTH = 6_371_000;
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sa-place-names");
        t.setDaemon(true);
        return t;
    });
    // Tiles already read, used on the reader thread only.
    private static final Map<String, List<Place>> TILES = keep(KEPT_TILES);
    private static PmTiles tilesFrom;

    private record Place(GeoPoint at, int kind, double size, String name, double x, double y, double z) {

        int rank() {
            return kind == COUNTRY ? 0 : kind == CITY ? 2 : 1;
        }
    }

    private record Label(BufferedImage image, int width, int height) {
    }

    private final Runnable repaint;
    private final Map<String, Label> labels = keep(KEPT_LABELS);
    private volatile List<Place> places = List.of();
    private Set<String> wanted = Set.of();
    private PmTiles source;

    PlaceNames(Runnable repaint) {
        this.repaint = repaint;
    }

    private static <V> Map<String, V> keep(int most) {
        return new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> e) {
                return size() > most;
            }
        };
    }

    void paint(Graphics2D g, Surface surface, int width, int height) {
        PmTiles tiles = MapData.tiles();
        if (tiles == null) {
            return;
        }
        Camera cam = surface.camera();
        Optional<GeoPoint> middle = cam.pickEllipsoid(cam.width() / 2.0, cam.height() / 2.0);
        GeoPoint center = middle.orElse(GeoPoint.of(cam.state().latitude(), cam.state().longitude()));
        double mpp = cam.groundResolution();
        if (!(mpp > 0)) {
            mpp = 2 * cam.state().height() * Math.tan(Math.toRadians(cam.state().fovY() / 2)) / cam.height();
        }
        gather(tiles, center, mpp);

        double lat = Math.toRadians(center.latitude());
        double lon = Math.toRadians(center.longitude());
        double cx = Math.cos(lat) * Math.cos(lon);
        double cy = Math.cos(lat) * Math.sin(lon);
        double cz = Math.sin(lat);
        // A tilted view reaches well past the middle of the map.
        double nearest = Math.cos(Math.min(mpp * Math.hypot(width, height) * 4 / EARTH, Math.PI / 2));
        double pixels = Math.max(1, g.getTransform().getScaleX());
        List<Rectangle> taken = new ArrayList<>();
        int names = 0;
        int tries = 0;
        for (Place p : places) {
            boolean city = p.kind == CITY;
            if (city && (p.size < mpp * PEOPLE_PER_METER || tries >= MAX_TRIES || names >= MAX_NAMES)) {
                break;
            }
            double side = p.size / mpp;
            if (!city && (side < (p.kind == COUNTRY ? COUNTRY_FROM_PX : STATE_FROM_PX) || side > REGION_UP_TO_PX)) {
                continue;
            }
            if (p.x * cx + p.y * cy + p.z * cz < nearest) {
                continue;
            }
            tries += city ? 1 : 0;
            Optional<Point2D.Double> spot = surface.project(p.at);
            if (spot.isEmpty() || spot.get().x < 0 || spot.get().y < 0 || spot.get().x > width
                || spot.get().y > height) {
                continue;
            }
            Label label = label(p, pixels);
            int x = (int) Math.round(spot.get().x - label.width / 2.0);
            int y = (int) Math.round(city ? spot.get().y - label.height - 2 : spot.get().y - label.height / 2.0);
            Rectangle box = new Rectangle(x, y, label.width, label.height + (city ? 6 : 0));
            if (taken.stream().anyMatch(box::intersects)) {
                continue;
            }
            taken.add(box);
            g.drawImage(label.image, x, y, label.width, label.height, null);
            if (city) {
                names++;
                Ellipse2D.Double dot = new Ellipse2D.Double(spot.get().x - 2.6, spot.get().y - 2.6, 5.2, 5.2);
                g.setColor(Color.WHITE);
                g.fill(dot);
                g.setStroke(new BasicStroke(1.2f));
                g.setColor(new Color(0, 0, 0, 210));
                g.draw(dot);
            }
        }
    }

    // Asks for the places in view when the view has moved to other tiles.
    private void gather(PmTiles tiles, GeoPoint center, double mpp) {
        double lat = Math.max(-85, Math.min(85, center.latitude()));
        double across = 156_543 * Math.cos(Math.toRadians(lat));
        int zoom = Math.max(0, Math.min(tiles.maxZoom(), (int) Math.ceil(Math.log(across / mpp) / Math.log(2)) - 2));
        Set<String> view = new TreeSet<>();
        // Coarser tiles carry the larger places seen far off in a tilted view.
        for (int z = zoom; z >= 0; z -= 2) {
            int n = 1 << z;
            int tx = (int) Math.floor((center.longitude() + 180) / 360 * n);
            double s = Math.sin(Math.toRadians(lat));
            int ty = (int) Math.floor((0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * n);
            int reach = z == zoom ? 3 : 1;
            for (int y = Math.max(0, ty - reach); y <= Math.min(n - 1, ty + reach); y++) {
                for (int dx = -reach; dx <= reach; dx++) {
                    view.add(z + "/" + Math.floorMod(tx + dx, n) + "/" + y);
                }
            }
        }
        if (view.equals(wanted) && tiles == source) {
            return;
        }
        wanted = view;
        source = tiles;
        READER.execute(() -> {
            if (wanted == view) {
                places = read(tiles, view);
                repaint.run();
            }
        });
    }

    private static List<Place> read(PmTiles tiles, Set<String> view) {
        if (tiles != tilesFrom) {
            TILES.clear();
            tilesFrom = tiles;
        }
        List<Place> all = new ArrayList<>();
        for (String key : view) {
            all.addAll(TILES.computeIfAbsent(key, k -> tile(tiles, k)));
        }
        all.sort(Comparator.comparingInt(Place::rank).thenComparing(Comparator.comparingDouble(Place::size).reversed())
            .thenComparing(Place::name));
        // The same place comes from tiles of several zooms.
        Set<String> seen = new HashSet<>();
        all.removeIf(p -> !seen.add(p.kind + p.name + p.size + Math.round(p.at.latitude()) + Math.round(p.at.longitude())));
        return all;
    }

    private static List<Place> tile(PmTiles tiles, String key) {
        String[] k = key.split("/");
        int z = Integer.parseInt(k[0]);
        int x = Integer.parseInt(k[1]);
        int y = Integer.parseInt(k[2]);
        List<Place> out = new ArrayList<>();
        try {
            byte[] raw = tiles.tile(z, x, y);
            for (VectorTile.Feature f : raw == null ? List.<VectorTile.Feature>of() : VectorTile.layer(raw, "names")) {
                for (double[] at : f.parts()) {
                    double lat = TileServer.latitude(y + at[1], z);
                    double lon = TileServer.longitude(x + at[0], z);
                    double a = Math.toRadians(lat);
                    double o = Math.toRadians(lon);
                    out.add(new Place(GeoPoint.of(lat, lon), (int) f.number("k"), f.number("s"), f.text("n"),
                        Math.cos(a) * Math.cos(o), Math.cos(a) * Math.sin(o), Math.sin(a)));
                }
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("place names {} could not be read: {}", key, e.toString());
        }
        return out;
    }

    // Draws each name once and keeps the picture.
    private Label label(Place p, double pixels) {
        float size = p.kind == COUNTRY ? 15f : p.kind != CITY ? 12.5f : p.size >= 1_000_000 ? 13.5f
            : p.size >= 100_000 ? 12.5f : 11.5f;
        String key = p.kind + "|" + size + "|" + pixels + "|" + p.name;
        Label known = labels.get(key);
        if (known != null) {
            return known;
        }
        Font font = new Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont(Theme.size(size));
        if (p.kind != CITY) {
            font = font.deriveFont(Map.of(TextAttribute.TRACKING, p.kind == COUNTRY ? 0.1 : 0.06));
        }
        String text = p.name.isBlank() ? " " : p.kind == COUNTRY ? p.name.toUpperCase(Locale.ROOT) : p.name;
        TextLayout layout = new TextLayout(text, font, new FontRenderContext(null, true, true));
        int w = (int) Math.ceil(layout.getAdvance()) + 2 * PAD;
        int h = (int) Math.ceil(layout.getAscent() + layout.getDescent()) + 2 * PAD;
        BufferedImage img = new BufferedImage((int) Math.ceil(w * pixels), (int) Math.ceil(h * pixels),
            BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.scale(pixels, pixels);
        Shape outline = layout.getOutline(AffineTransform.getTranslateInstance(PAD, PAD + layout.getAscent()));
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0, 0, 0, 210));
        g.draw(outline);
        g.setColor(p.kind == COUNTRY ? new Color(0xFFE07A) : p.kind == CITY ? Color.WHITE : new Color(0xBFE3FF));
        g.fill(outline);
        g.dispose();
        Label made = new Label(img, w, h);
        labels.put(key, made);
        return made;
    }
}
