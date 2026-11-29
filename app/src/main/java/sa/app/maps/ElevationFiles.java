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

/** DTED elevation cells loaded from the user's files, which take the place of downloaded heights where they cover. */
public final class ElevationFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ElevationFiles.class);

    /** One loaded elevation model: the files or folder it came from and its cells. */
    public record Model(String name, Path source, List<Dted.Cell> cells) {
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

    /** Loads every DTED file under a file or folder as one model, and returns how many cells it read. */
    public int load(Path source) throws IOException {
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
        models.removeIf(m -> m.source().equals(source));
        models.add(new Model(source.getFileName().toString(), source, List.copyOf(cells)));
        reindex();
        listeners.forEach(Runnable::run);
        return cells.size();
    }

    /** Forgets one model. */
    public void unload(Model model) {
        models.remove(model);
        reindex();
        listeners.forEach(Runnable::run);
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
        if (best.isEmpty()) {
            return false;
        }
        for (int lat = (int) Math.floor(south); lat < Math.ceil(north); lat++) {
            for (int lon = (int) Math.floor(west); lon < Math.ceil(east); lon++) {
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

    private static boolean isDted(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".dt0") || n.endsWith(".dt1") || n.endsWith(".dt2") || n.endsWith(".dt3");
    }

    /** Joins model sources for saving in settings. */
    public static String join(Collection<Path> sources) {
        return String.join("\n", sources.stream().map(Path::toString).toList());
    }
}
