package sa.app.maps;

import java.util.List;
import java.util.Map;
import sa.app.Settings;
import sa.engine.ImagerySource;
import sa.engine.TilesetSource;

/**
 * The maps offered out of the box. Keyless ones work at once; keyed ones (Google, Bing, Cesium ion)
 * appear once their key is set in Settings.
 */
public final class MapCatalog {

    /** A catalogue entry; {@code keySetting} names the setting it needs, or is null. */
    public record Entry(String id, String group, String name, String keySetting, Kind kind) {
    }

    public enum Kind { IMAGERY, OVERLAY, SURFACE, MODELS }

    private static final String GIBS = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/";

    public static final List<Entry> ENTRIES = List.of(
        new Entry("esri-imagery", "Imagery", "Esri World Imagery", null, Kind.IMAGERY),
        new Entry("osm", "Imagery", "OpenStreetMap", null, Kind.IMAGERY),
        new Entry("opentopo", "Imagery", "OpenTopoMap", null, Kind.IMAGERY),
        new Entry("google-satellite", "Imagery", "Google Satellite", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("google-hybrid", "Imagery", "Google Hybrid", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("google-roadmap", "Imagery", "Google Roadmap", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("google-terrain", "Imagery", "Google Terrain", Settings.GOOGLE_KEY, Kind.IMAGERY),
        new Entry("bing-aerial", "Imagery", "Bing Aerial", Settings.BING_KEY, Kind.IMAGERY),
        new Entry("bing-road", "Imagery", "Bing Road", Settings.BING_KEY, Kind.IMAGERY),
        new Entry("goes-east-geocolor", "Live satellite", "GOES-East GeoColor (10 min)", null, Kind.OVERLAY),
        new Entry("goes-west-geocolor", "Live satellite", "GOES-West GeoColor (10 min)", null, Kind.OVERLAY),
        new Entry("goes-east-ir", "Live satellite", "GOES-East infrared (10 min)", null, Kind.OVERLAY),
        new Entry("himawari-ir", "Live satellite", "Himawari infrared (10 min)", null, Kind.OVERLAY),
        new Entry("modis-terra", "Live satellite", "MODIS Terra true colour (daily)", null, Kind.OVERLAY),
        new Entry("viirs-snpp", "Live satellite", "VIIRS true colour (daily)", null, Kind.OVERLAY),
        new Entry("ion-world-terrain", "Terrain", "Cesium World Terrain", Settings.ION_TOKEN, Kind.SURFACE),
        new Entry("google-3d", "3D", "Google Photorealistic 3D Tiles", Settings.GOOGLE_KEY, Kind.MODELS),
        new Entry("ion-osm-buildings", "3D", "Cesium OSM Buildings", Settings.ION_TOKEN, Kind.MODELS));

    private MapCatalog() {
    }

    public static ImagerySource imagery(String id, Settings s) {
        String g = s.get(Settings.GOOGLE_KEY, "");
        String b = s.get(Settings.BING_KEY, "");
        return switch (id) {
            case "esri-imagery" -> xyz("Esri World Imagery",
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}", 19,
                "Esri, Maxar, Earthstar Geographics", 0);
            case "osm" -> xyz("OpenStreetMap", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", 19,
                "© OpenStreetMap contributors", 0);
            case "opentopo" -> xyz("OpenTopoMap", "https://tile.opentopomap.org/{z}/{x}/{y}.png", 17,
                "© OpenStreetMap contributors, SRTM | © OpenTopoMap (CC-BY-SA)", 0);
            case "google-satellite" -> new ImagerySource.Google2D("Google Satellite", g, "satellite", List.of());
            case "google-hybrid" -> new ImagerySource.Google2D("Google Hybrid", g, "satellite", List.of("layerRoadmap"));
            case "google-roadmap" -> new ImagerySource.Google2D("Google Roadmap", g, "roadmap", List.of());
            case "google-terrain" -> new ImagerySource.Google2D("Google Terrain", g, "terrain", List.of("layerRoadmap"));
            case "bing-aerial" -> new ImagerySource.Bing("Bing Aerial", b, "Aerial");
            case "bing-road" -> new ImagerySource.Bing("Bing Road", b, "RoadOnDemand");
            case "goes-east-geocolor" -> gibs("GOES-East GeoColor", "GOES-East_ABI_GeoColor", "GoogleMapsCompatible_Level7", "png", 600);
            case "goes-west-geocolor" -> gibs("GOES-West GeoColor", "GOES-West_ABI_GeoColor", "GoogleMapsCompatible_Level7", "png", 600);
            case "goes-east-ir" -> gibs("GOES-East infrared", "GOES-East_ABI_Band13_Clean_Infrared", "GoogleMapsCompatible_Level6", "png", 600);
            case "himawari-ir" -> gibs("Himawari infrared", "Himawari_AHI_Band13_Clean_Infrared", "GoogleMapsCompatible_Level6", "png", 600);
            case "modis-terra" -> gibs("MODIS Terra true colour", "MODIS_Terra_CorrectedReflectance_TrueColor", "GoogleMapsCompatible_Level9", "jpg", 86_400);
            case "viirs-snpp" -> gibs("VIIRS true colour", "VIIRS_SNPP_CorrectedReflectance_TrueColor", "GoogleMapsCompatible_Level9", "jpg", 86_400);
            default -> throw new IllegalArgumentException("not an imagery entry: " + id);
        };
    }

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

    private static ImagerySource xyz(String name, String url, int maxLevel, String credit, int refresh) {
        return new ImagerySource.UrlTemplate(name, url, Map.of(), 0, maxLevel, 256, false, credit, refresh);
    }

    // GIBS publishes GOES about an hour late; its "default" time is always the newest frame and is
    // sent no-store, so every refresh fetches the latest instead of a cached tile
    private static ImagerySource gibs(String name, String layer, String matrixSet, String ext, int refresh) {
        String time = "default";
        int max = Integer.parseInt(matrixSet.substring(matrixSet.lastIndexOf("Level") + 5));
        return new ImagerySource.UrlTemplate(name, GIBS + layer + "/default/" + time + "/" + matrixSet
            + "/{z}/{y}/{x}." + ext, Map.of(), 0, max, 256, false, "NASA GIBS", refresh);
    }
}
