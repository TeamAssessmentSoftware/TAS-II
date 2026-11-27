package sa.app.maps;

import java.util.List;
import java.util.Map;
import sa.app.Settings;
import sa.engine.ImagerySource;
import sa.engine.TilesetSource;

/**
 * The layers listed in the Maps pane out of the box. They follow TAKX's defaults where those are
 * public (USGS imagery and topo, OpenStreetMap); TAKX's TAK-hosted layers need TAK.gov servers, so
 * they are not here. Google, Bing and Cesium ion appear once their key is set under Settings.
 * Any other server, live feeds included, is added with Maps ▸ Connect to Imagery Server.
 */
public final class MapCatalog {

    /** One entry in the Maps pane; {@code keySetting} names the setting holding its key, or is null. */
    public record Entry(String id, String group, String name, String keySetting, Kind kind) {
    }

    /** Which Maps pane section an entry belongs in: draped imagery, the globe surface, or 3D models. */
    public enum Kind { IMAGERY, SURFACE, MODELS }

    private static final String USGS = "https://basemap.nationalmap.gov/arcgis/rest/services/";

    public static final List<Entry> ENTRIES = List.of(
        new Entry("usgs-naip-plus", "Imagery", "USGS NAIP Plus", null, Kind.IMAGERY),
        new Entry("usgs-imagery", "Imagery", "USGS Imagery", null, Kind.IMAGERY),
        new Entry("usgs-topo", "Imagery", "USGS Topo", null, Kind.IMAGERY),
        new Entry("osm", "Imagery", "Open Street Map", null, Kind.IMAGERY),
        new Entry("google-satellite", "Imagery", "Google Satellite", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("google-hybrid", "Imagery", "Google Hybrid", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("google-roadmap", "Imagery", "Google Roadmap", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("google-terrain", "Imagery", "Google Terrain", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("bing-aerial", "Imagery", "Bing Aerial", Settings.BING_KEY, Kind.IMAGERY),
        new Entry("bing-road", "Imagery", "Bing Road", Settings.BING_KEY, Kind.IMAGERY),
        new Entry("ion-world-terrain", "Terrain", "Cesium World Terrain", Settings.ION_TOKEN, Kind.SURFACE),
        new Entry("google-3d", "3D", "Google Photorealistic 3D Tiles", Settings.GOOGLE_KEY, Kind.MODELS),
        new Entry("ion-osm-buildings", "3D", "Cesium OSM Buildings", Settings.ION_TOKEN, Kind.MODELS));

    private MapCatalog() {
    }

    /** Builds the engine source for an imagery entry, with the user's key where the service needs one. */
    public static ImagerySource imagery(String id, Settings s) {
        String g = s.get(Settings.GOOGLE_KEY, "");
        String b = s.get(Settings.BING_KEY, "");
        return switch (id) {
            // NAIP Plus is an image service, so it is asked for through its WMS endpoint
            case "usgs-naip-plus" -> new ImagerySource.Wms("USGS NAIP Plus",
                "https://imagery.nationalmap.gov/arcgis/services/USGSNAIPPlus/ImageServer/WMSServer", "USGSNAIPPlus",
                "image/png", Map.of(), 18, "USGS", 0);
            case "usgs-imagery" -> xyz("USGS Imagery", USGS + "USGSImageryOnly/MapServer/tile/{z}/{y}/{x}", 16, "USGS");
            case "usgs-topo" -> xyz("USGS Topo", USGS + "USGSTopo/MapServer/tile/{z}/{y}/{x}", 16, "USGS");
            case "osm" -> xyz("Open Street Map", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", 19,
                "© OpenStreetMap contributors");
            case "google-satellite" -> new ImagerySource.Google2D("Google Satellite", g, "satellite", List.of());
            case "google-hybrid" -> new ImagerySource.Google2D("Google Hybrid", g, "satellite", List.of("layerRoadmap"));
            case "google-roadmap" -> new ImagerySource.Google2D("Google Roadmap", g, "roadmap", List.of());
            case "google-terrain" -> new ImagerySource.Google2D("Google Terrain", g, "terrain", List.of("layerRoadmap"));
            case "bing-aerial" -> new ImagerySource.Bing("Bing Aerial", b, "Aerial");
            case "bing-road" -> new ImagerySource.Bing("Bing Road", b, "RoadOnDemand");
            default -> throw new IllegalArgumentException("not an imagery entry: " + id);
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
        return ENTRIES.stream().filter(e -> e.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("unknown map " + id));
    }

    private static ImagerySource xyz(String name, String url, int maxLevel, String credit) {
        return new ImagerySource.UrlTemplate(name, url, Map.of(), 0, maxLevel, 256, false, credit, 0);
    }
}
