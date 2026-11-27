package sa.engine;

import java.util.List;
import java.util.Map;

/**
 * A raster layer draped on the globe. Headers carry API keys or tokens for services that want them
 * in a header; {@code refreshSeconds} above zero reloads the layer on that interval, for live feeds.
 */
public sealed interface ImagerySource {

    String name();

    Map<String, String> headers();

    int refreshSeconds();

    /** XYZ tiles: {x}, {y} and {z} as XYZ servers use them (row 0 in the north), or {-y} for TMS rows. */
    record UrlTemplate(String name, String url, Map<String, String> headers, int minLevel, int maxLevel,
                       int tileSize, boolean geographic, String credit, int refreshSeconds) implements ImagerySource {
    }

    record Wms(String name, String url, String layers, String format, Map<String, String> headers, int maxLevel,
               String credit, int refreshSeconds) implements ImagerySource {
    }

    /** OGC WMTS in KVP or RESTful form; time-stamped products can put the date straight in the URL. */
    record Wmts(String name, String url, String layer, String style, String tileMatrixSet, String format,
                boolean geographic, Map<String, String> headers, int maxLevel, String credit,
                int refreshSeconds) implements ImagerySource {
    }

    record Tms(String name, String url, String fileExtension, Map<String, String> headers, int maxLevel,
               String credit, int refreshSeconds) implements ImagerySource {
    }

    /** Bing Maps with your own key. Style is Aerial, AerialWithLabelsOnDemand, RoadOnDemand and so on. */
    record Bing(String name, String key, String style) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }

    /** A Cesium ion imagery asset; options is the asset's JSON options, such as {"mapType":"roadmap"}, or null. */
    record Ion(String name, long assetId, String token, String options) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }

    /** Azure Maps with your own subscription key; tilesetId is e.g. microsoft.imagery or microsoft.base.road. */
    record Azure(String name, String key, String tilesetId) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }

    /**
     * Google Maps Platform Map Tiles API (2D) with your own key.
     * mapType is satellite, roadmap or terrain; layerTypes adds layerRoadmap, layerStreetview and so on.
     */
    record Google2D(String name, String key, String mapType, List<String> layerTypes) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }
}
