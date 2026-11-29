package sa.app.maps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.core.dted.Dted;

/** DTED cells and Terrarium height tiles loaded from the user's files, used ahead of downloaded heights where they cover. */
public final class ElevationFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ElevationFiles.class);

    /** One loaded elevation model: the files or folder it came from, and its DTED cells or its height tiles. */
    public record Model(String name, Path source, List<Dted.Cell> cells, ImageryFiles.SqliteTiles heights) {
        /** Whether the model is a file of Terrarium height tiles from Map Set Builder rather than DTED. */
        public boolean isTiles() {
            return heights != null;
        }
    }

    private final List<Model> models = new CopyOnWriteArrayList<>();
    // The most detailed cell for each whole degree of latitude and longitude.
    private final Map<Long, Dted.Cell> best = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public List<Model> models() {
        return List.copyOf(models);
    }

    public boolean isEmpty() {
        return best.isEmpty();
    }

    /** Loads every DTED file under a file or folder as one model, or a height tile file, and returns the DTED cells read. */
    public int load(Path source) throws IOException {
        if (isTiles(source)) {
            ImageryFiles.SqliteTiles heights = ImageryFiles.openHeights(source);
            replace(new Model(source.getFileName().toString(), source, List.of(), heights));
            return 0;
        }
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(source)) {
            try (Stream<Path> walk = Files.walk(source, 6)) {
                walk.filter(Files::isRegularFile).filter(ElevationFiles::isDted).sorted().forEach(files::add);
            }
        } else if (isDted(source)) {
            files.add(source);
        }
        List<Dted.Cell> cells = new ArrayList<>();
        for (Path f : files) {
            try {
                cells.add(Dted.read(f));
            } catch (IOException e) {
                LOG.warn("skipped {}: {}", f, e.getMessage());
            }
        }
        if (cells.isEmpty()) {
            throw new IOException("no DTED cells in " + source);
        }
        replace(new Model(source.getFileName().toString(), source, List.copyOf(cells), null));
        return cells.size();
    }

    // Puts a model in place of any loaded from the same place.
    private void replace(Model fresh) {
        for (Model old : models) {
            if (old.source().equals(fresh.source())) {
                models.remove(old);
                if (old.isTiles()) {
                    old.heights().close();
                }
            }
        }
        models.add(fresh);
        reindex();
        listeners.forEach(Runnable::run);
    }

    /** Forgets one model. */
    public void unload(Model model) {
        if (models.remove(model) && model.isTiles()) {
            model.heights().close();
        }
        reindex();
        listeners.forEach(Runnable::run);
    }

    /** A Terrarium height tile as stored PNG bytes from the loaded height files, or null where none holds it. */
    public byte[] heightTile(int z, int x, int y) {
        for (Model m : models) {
            if (m.isTiles()) {
                try {
                    byte[] b = m.heights().stored(z, x, y);
                    if (b != null) {
                        return b;
                    }
                } catch (IOException e) {
                    LOG.debug("height tile {}/{}/{} from {}: {}", z, x, y, m.name(), e.getMessage());
                }
            }
        }
        return null;
    }

    /** The height above sea level at a point from the most detailed loaded cell, or NaN where none covers it. */
    public double height(double lat, double lon) {
        Dted.Cell c = best.get(key((int) Math.floor(lat), (int) Math.floor(lon)));
        if (c != null && c.covers(lat, lon)) {
            return c.height(lat, lon);
        }
        // A point on a cell's north or east edge, or its corner, belongs to the cells below and to the west too.
        int south = (int) Math.ceil(lat) - 1;
        int west = (int) Math.ceil(lon) - 1;
        for (long k : new long[] {key(south, (int) Math.floor(lon)), key((int) Math.floor(lat), west), key(south, west)}) {
            Dted.Cell edge = best.get(k);
            if (edge != null && edge.covers(lat, lon)) {
                return edge.height(lat, lon);
            }
        }
        return Double.NaN;
    }

    /** Whether loaded cells cover a whole latitude and longitude box. */
    public boolean covers(double west, double south, double east, double north) {
        if (best.isEmpty() || Double.isNaN(west + south + east + north)) {
            return false;
        }
        int firstLat = (int) Math.floor(Math.max(-90, Math.min(90, south)));
        int lastLat = (int) Math.ceil(Math.max(-90, Math.min(90, north)));
        int firstLon = (int) Math.floor(Math.max(-180, Math.min(180, west)));
        int lastLon = (int) Math.ceil(Math.max(-180, Math.min(180, east)));
        for (int lat = firstLat; lat < lastLat; lat++) {
            for (int lon = firstLon; lon < lastLon; lon++) {
                if (!best.containsKey(key(lat, lon))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Every loaded cell, coarsest first, so finer cells are drawn over them. */
    public List<Dted.Cell> cells() {
        return models.stream().flatMap(m -> m.cells().stream())
            .sorted(Comparator.comparingInt(Dted.Cell::level)).toList();
    }

    private void reindex() {
        best.clear();
        for (Model m : models) {
            for (Dted.Cell c : m.cells()) {
                best.merge(key((int) Math.round(c.south()), (int) Math.round(c.west())), c,
                    (a, b) -> b.latStep() < a.latStep() ? b : a);
            }
        }
    }

    private static long key(int lat, int lon) {
        return (long) (lat + 90) * 1000 + (lon + 180);
    }

    private static boolean isTiles(Path p) {
        return Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mbtiles");
    }

    private static boolean isDted(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".dt0") || n.endsWith(".dt1") || n.endsWith(".dt2") || n.endsWith(".dt3");
    }

    /** Joins model sources for saving in settings. */
    public static String join(Collection<Path> sources) {
        return String.join("\n", sources.stream().map(Path::toString).toList());
    }
}
