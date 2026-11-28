package sa.engine.cesium;

/** Tile primitive from Cesium Native, valid only inside the callback. */
public record NativePrimitive(
    double[] model,
    long positions,
    long normals,
    long[] overlayUv,
    long baseUv,
    long indices,
    long basePixels,
    float[] baseColor,
    int vertexCount,
    int indexCount,
    int baseWidth,
    int baseHeight) {
}
