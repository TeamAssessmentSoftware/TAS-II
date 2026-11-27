package sa.engine;

import java.util.Map;

/** Terrain or 3D content streamed by Cesium Native. */
public sealed interface TilesetSource {

    String name();

    /** The smooth WGS84 ellipsoid: no terrain, works offline. */
    record Ellipsoid(String name) implements TilesetSource {
    }

    /** A 3D Tiles tileset.json, or a quantized-mesh terrain layer.json, by URL or file: path. */
    record Url(String name, String url, Map<String, String> headers) implements TilesetSource {
    }

    /** Any Cesium ion asset: World Terrain, OSM Buildings, your own uploads. */
    record Ion(String name, long assetId, String token) implements TilesetSource {
    }

    /** Google Photorealistic 3D Tiles with your own Map Tiles API key. */
    record GooglePhotorealistic(String name, String key) implements TilesetSource {
        public Url asUrl() {
            String encoded = java.net.URLEncoder.encode(key, java.nio.charset.StandardCharsets.UTF_8);
            return new Url(name, "https://tile.googleapis.com/v1/3dtiles/root.json?key=" + encoded, Map.of());
        }
    }
}
