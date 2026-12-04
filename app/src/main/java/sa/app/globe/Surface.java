package sa.app.globe;

import java.awt.geom.Point2D;
import java.util.Optional;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;

/** Projects map points from where they sit on the terrain the globe draws. */
record Surface(Camera camera, CameraController.Ground ground) {

    Optional<Point2D.Double> project(GeoPoint p) {
        double h = ground == null ? Double.NaN : ground.at(p.latitude(), p.longitude());
        return camera.project(p.withHeight(Double.isNaN(h) ? 0 : h));
    }
}
