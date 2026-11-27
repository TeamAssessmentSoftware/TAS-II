package sa.engine.cesium;

/**
 * One tile primitive as Cesium Native handed it over. Addresses point into native memory and are
 * only valid inside the event callback that delivered them; zero means absent.
 */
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
