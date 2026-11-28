package sa.engine;

import java.util.Map;

/** Terrain or 3D content streamed by Cesium Native. */
public sealed interface TilesetSource {

    String name();

    /** Smooth WGS84 ellipsoid with no terrain. */
    record Ellipsoid(String name) implements TilesetSource {
    }

    /** 3D Tiles or quantized-mesh terrain by URL. */
    record Url(String name, String url, Map<String, String> headers) implements TilesetSource {
    }

    /** Cesium ion asset. */
    record Ion(String name, long assetId, String token) implements TilesetSource {
    }

    /** Google Photorealistic 3D Tiles with the user's key. */
    record GooglePhotorealistic(String name, String key) implements TilesetSource {
        public Url asUrl() {
            String encoded = java.net.URLEncoder.encode(key, java.nio.charset.StandardCharsets.UTF_8);
            return new Url(name, "https://tile.googleapis.com/v1/3dtiles/root.json?key=" + encoded, Map.of());
        }
    }
}
