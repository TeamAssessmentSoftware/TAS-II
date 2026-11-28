package sa.engine;

import java.util.List;
import java.util.Map;

/** Raster layer draped on the globe. */
public sealed interface ImagerySource {

    String name();

    Map<String, String> headers();

    int refreshSeconds();

    /** XYZ tile server URL, with {-y} for TMS rows. */
    record UrlTemplate(String name, String url, Map<String, String> headers, int minLevel, int maxLevel,
                       int tileSize, boolean geographic, String credit, int refreshSeconds) implements ImagerySource {
    }

    record Wms(String name, String url, String layers, String format, Map<String, String> headers, int maxLevel,
               String credit, int refreshSeconds) implements ImagerySource {
    }

    /** OGC WMTS in KVP or RESTful form. */
    record Wmts(String name, String url, String layer, String style, String tileMatrixSet, String format,
                boolean geographic, Map<String, String> headers, int maxLevel, String credit,
                int refreshSeconds) implements ImagerySource {
    }

    record Tms(String name, String url, String fileExtension, Map<String, String> headers, int maxLevel,
               String credit, int refreshSeconds) implements ImagerySource {
    }

    /** Bing Maps with the user's key. */
    record Bing(String name, String key, String style) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }

    /** Cesium ion imagery asset with optional JSON options. */
    record Ion(String name, long assetId, String token, String options) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }

    /** Azure Maps with the user's subscription key. */
    record Azure(String name, String key, String tilesetId) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }

    /** Google Map Tiles API 2D imagery with the user's key. */
    record Google2D(String name, String key, String mapType, List<String> layerTypes) implements ImagerySource {
        public Map<String, String> headers() {
            return Map.of();
        }

        public int refreshSeconds() {
            return 0;
        }
    }
}
