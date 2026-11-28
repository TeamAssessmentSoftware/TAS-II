package sa.app.maps;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import sa.app.Settings;
import sa.engine.ImagerySource;
import sa.engine.TilesetSource;

/**
 * Every map the Maps pane offers: TAKX's public default USGS NAIP Plus, the USGS and OpenStreetMap
 * imagery and the keyed Google and Bing maps in catalog.json, and the terrain and 3D entries listed
 * here. Keyed maps appear once their provider's key is set under Settings ▸ Tool Preferences; any
 * other server is added with Maps ▸ Connect to Imagery Server, as in TAKX.
 */
public final class MapCatalog {

    /** One map. keySetting names the settings entry holding its key, or is null for keyless maps. */
    public record Entry(String id, String group, String name, String keySetting, Kind kind, boolean regional,
                        JsonObject spec) {
    }

    /** A provider whose maps need the user's own key, with where to get one. */
    public record Provider(String id, String name, String keyName, String signupUrl, String note) {
        public String setting() {
            return "keys." + id;
        }
    }

    /** Which Maps pane section an entry belongs in: draped imagery, the globe surface, or 3D models. */
    public enum Kind { IMAGERY, SURFACE, MODELS }

    public static final List<Entry> ENTRIES;
    public static final List<Provider> PROVIDERS;
    private static final Map<String, Entry> BY_ID = new LinkedHashMap<>();

    static {
        JsonObject root = load();
        List<Provider> providers = new ArrayList<>();
        for (JsonElement el : root.getAsJsonArray("providers")) {
            JsonObject p = el.getAsJsonObject();
            providers.add(new Provider(p.get("id").getAsString(), p.get("name").getAsString(),
                p.get("keyName").getAsString(), p.get("signupUrl").getAsString(), p.get("note").getAsString()));
        }
        List<Entry> entries = new ArrayList<>();
        // TAKX's default imagery, not in the TAS list
        JsonObject naip = new JsonObject();
        naip.addProperty("type", "wms");
        naip.addProperty("url", "https://imagery.nationalmap.gov/arcgis/services/USGSNAIPPlus/ImageServer/WMSServer");
        naip.addProperty("layer", "USGSNAIPPlus");
        naip.addProperty("maxLevel", 18);
        naip.addProperty("credit", "USGS");
        entries.add(new Entry("usgs-naip-plus", "Imagery", "USGS NAIP Plus", null, Kind.IMAGERY, false, naip));
        for (JsonElement el : root.getAsJsonArray("maps")) {
            JsonObject m = el.getAsJsonObject();
            String provider = m.has("provider") && !m.get("provider").isJsonNull() ? m.get("provider").getAsString() : null;
            boolean regional = m.has("region") && m.get("region").getAsBoolean();
            entries.add(new Entry(m.get("id").getAsString(), m.get("group").getAsString(), m.get("name").getAsString(),
                provider == null ? null : "keys." + provider, Kind.IMAGERY, regional, m));
        }
        // terrain from open height data, served by TerrainServer; needs no key
        entries.add(new Entry("terrain", "Terrain", "World Terrain", null, Kind.SURFACE, false, new JsonObject()));
        entries.add(new Entry("ion-world-terrain", "Terrain", "Cesium World Terrain", Settings.ION_TOKEN, Kind.SURFACE,
            false, new JsonObject()));
        entries.add(new Entry("google-3d", "3D", "Google Photorealistic 3D Tiles", Settings.GOOGLE_KEY, Kind.MODELS,
            false, new JsonObject()));
        entries.add(new Entry("ion-osm-buildings", "3D", "Cesium OSM Buildings", Settings.ION_TOKEN, Kind.MODELS,
            false, new JsonObject()));
        entries.forEach(e -> BY_ID.putIfAbsent(e.id(), e));
        ENTRIES = Collections.unmodifiableList(entries);
        PROVIDERS = Collections.unmodifiableList(providers);
    }

    private MapCatalog() {
    }

    private static JsonObject load() {
        try (InputStream in = MapCatalog.class.getResourceAsStream("/sa/app/maps/catalog.json")) {
            if (in == null) {
                throw new IllegalStateException("catalog.json missing; run tools/maps/import_tas_catalog.py");
            }
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Builds the engine source for an imagery entry, putting the user's key in where the service needs one. */
    public static ImagerySource imagery(String id, Settings s) {
        Entry e = entry(id);
        JsonObject m = e.spec();
        String key = e.keySetting() == null ? "" : s.get(e.keySetting(), "");
        int max = m.has("maxLevel") ? m.get("maxLevel").getAsInt() : 19;
        String credit = m.has("credit") ? m.get("credit").getAsString() : "";
        String type = m.get("type").getAsString();
        return switch (type) {
            case "google" -> new ImagerySource.Google2D(e.name(), key, m.get("layer").getAsString(), strings(m, "layerTypes"));
            case "bing" -> new ImagerySource.Bing(e.name(), key, m.get("layer").getAsString());
            case "azure" -> new ImagerySource.Azure(e.name(), key, m.get("layer").getAsString());
            case "ion" -> new ImagerySource.Ion(e.name(), m.get("asset").getAsLong(), key,
                m.has("options") && !m.get("options").isJsonNull() ? m.get("options").getAsString() : null);
            case "wms" -> new ImagerySource.Wms(e.name(), m.get("url").getAsString(), m.get("layer").getAsString(),
                "image/png", Map.of(), max, credit, 0);
            // below minLevel some services answer 404 for every tile, so nothing is asked for there
            default -> new ImagerySource.UrlTemplate(e.name(), m.get("url").getAsString().replace("{key}", key),
                Map.of(), m.has("minLevel") ? m.get("minLevel").getAsInt() : 0, max, 256, false, credit, 0);
        };
    }

    /** Builds the engine source for a terrain or 3D entry. */
    public static TilesetSource tileset(String id, Settings s) {
        String ion = s.get(Settings.ION_TOKEN, "");
        return switch (id) {
            case "ion-world-terrain" -> new TilesetSource.Ion("Cesium World Terrain", 1, ion);
            case "google-3d" -> new TilesetSource.GooglePhotorealistic("Google Photorealistic 3D Tiles",
                s.get(Settings.GOOGLE_KEY, ""));
            case "ion-osm-buildings" -> new TilesetSource.Ion("Cesium OSM Buildings", 96188, ion);
            default -> throw new IllegalArgumentException("not a tileset entry: " + id);
        };
    }

    public static Entry entry(String id) {
        Entry e = BY_ID.get(id);
        if (e == null) {
            throw new IllegalArgumentException("unknown map " + id);
        }
        return e;
    }

    private static List<String> strings(JsonObject m, String field) {
        List<String> out = new ArrayList<>();
        if (m.has(field)) {
            JsonArray a = m.getAsJsonArray(field);
            a.forEach(x -> out.add(x.getAsString()));
        }
        return out;
    }
}
