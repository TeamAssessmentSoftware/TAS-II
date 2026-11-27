package sa.engine.cesium;

import java.util.List;

/** Receives tile and raster lifecycle events on the render thread, in the order Cesium produced them. */
public interface TileEvents {

    void tileReady(long tile, List<NativePrimitive> primitives);

    void tileFree(long tile);

    /** RGBA8 pixels, rows north to south. */
    void rasterReady(long raster, int overlayId, int width, int height, long pixels);

    void rasterFree(long raster);

    void rasterAttach(long tile, int slot, long raster, int overlayId, double tx, double ty, double sx, double sy);

    void rasterDetach(long tile, int slot, long raster);
}
