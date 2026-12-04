package sa.app.maps;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.Product;
import sa.app.plugins.PluginStore;
import sa.core.tiles.PmTiles;

/** World borders and place names, downloaded once from the Team Assessment Software server. */
public final class MapData {

    public static final String BASE = "https://tas-services.pages.dev/data/";
    private static final String FILE = "overlays.pmtiles";
    private static final Logger LOG = LoggerFactory.getLogger(MapData.class);
    private static volatile PmTiles tiles;

    private MapData() {
    }

    /** The loaded map data, or null before it has been downloaded. */
    public static PmTiles tiles() {
        return tiles;
    }

    /** Loads the saved copy, then fetches a newer one when asked, and runs a task after each load. */
    public static void start(boolean download, Runnable loaded) {
        Path file = Product.dataDir().resolve("map-data").resolve(FILE);
        Thread t = new Thread(() -> {
            boolean have = load(file, loaded);
            if (!download || have && System.getenv("SA_NO_UPDATE") != null) {
                return;
            }
            try {
                if (update(BASE, file)) {
                    load(file, loaded);
                }
            } catch (IOException | RuntimeException e) {
                if (have) {
                    LOG.info("map data update skipped: {}", e.toString());
                } else {
                    LOG.warn("Borders and place names could not be downloaded: {}", e.getMessage());
                }
            }
        }, "sa-map-data");
        t.setDaemon(true);
        t.start();
    }

    private static boolean load(Path file, Runnable loaded) {
        if (!Files.exists(file)) {
            return false;
        }
        try {
            tiles = new PmTiles(Files.readAllBytes(file));
        } catch (IOException | RuntimeException e) {
            LOG.warn("the saved borders and place names could not be read: {}", e.toString());
            return false;
        }
        loaded.run();
        return true;
    }

    /** Downloads the file when the server's copy differs, and says whether it did. */
    static boolean update(String base, Path file) throws IOException {
        String wanted = null;
        String json = new String(PluginStore.get(base + "index.json"), StandardCharsets.UTF_8);
        for (JsonElement e : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("files")) {
            JsonObject o = e.getAsJsonObject();
            if (FILE.equals(o.get("file").getAsString())) {
                wanted = o.get("sha256").getAsString();
            }
        }
        if (wanted == null) {
            throw new IOException("the server does not offer " + FILE);
        }
        if (Files.exists(file) && wanted.equals(PluginStore.sha256(Files.readAllBytes(file)))) {
            return false;
        }
        byte[] body = PluginStore.get(base + FILE);
        if (!wanted.equals(PluginStore.sha256(body))) {
            throw new IOException(FILE + " does not match its checksum");
        }
        Files.createDirectories(file.getParent());
        Path part = file.resolveSibling(FILE + ".part");
        Files.write(part, body);
        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }
}
