package sa.app.globe;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.Timer;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.CameraState;
import sa.engine.GlobeView;

/**
 * The one writer of a globe's camera. Mouse, Go To, follow mode and linked globes all move the
 * camera through here, so nothing fights over it. EDT only.
 */
public final class CameraController {

    private final GlobeView view;
    private final List<Consumer<CameraState>> moved = new CopyOnWriteArrayList<>();
    private Timer flight;
    private boolean locked;

    public CameraController(GlobeView view) {
        this.view = view;
    }

    public CameraState state() {
        return view.camera();
    }

    public void addMoveListener(Consumer<CameraState> l) {
        moved.add(l);
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
    }

    public boolean isLocked() {
        return locked;
    }

    /** Jumps without animation, for linked globes and restored sessions. */
    public void set(CameraState s) {
        stopFlight();
        apply(s);
    }

    /** Keeps the point that was under {@code from} under {@code to}. */
    public void pan(double fromX, double fromY, double toX, double toY) {
        if (locked) {
            return;
        }
        stopFlight();
        Camera cam = view.currentCamera();
        Optional<GeoPoint> a = cam.pickEllipsoid(fromX, fromY);
        Optional<GeoPoint> b = cam.pickEllipsoid(toX, toY);
        if (a.isEmpty() || b.isEmpty()) {
            return;
        }
        CameraState s = cam.state();
        double dLat = a.get().latitude() - b.get().latitude();
        double dLon = GeoPoint.normalizeLongitude(a.get().longitude() - b.get().longitude());
        apply(s.withPosition(s.latitude() + dLat, s.longitude() + dLon));
    }

    /** factor below 1 zooms in, toward the pixel under the pointer. */
    public void zoom(double factor, double atX, double atY) {
        if (locked) {
            return;
        }
        stopFlight();
        Camera cam = view.currentCamera();
        CameraState s = cam.state();
        double h = clampHeight(s.height() * factor);
        double realFactor = h / s.height();
        Optional<GeoPoint> anchor = cam.pickEllipsoid(atX, atY);
        if (anchor.isPresent() && s.height() < 5_000_000) {
            GeoPoint g = anchor.get();
            double lat = g.latitude() + (s.latitude() - g.latitude()) * realFactor;
            double lon = g.longitude() + GeoPoint.normalizeLongitude(s.longitude() - g.longitude()) * realFactor;
            apply(new CameraState(lat, lon, h, s.heading(), s.pitch(), s.fovY()));
        } else {
            apply(s.withHeight(h));
        }
    }

    /** Orbits around the ground point at the centre of the view. */
    public void orbit(double dHeading, double dPitch) {
        stopFlight();
        Camera cam = view.currentCamera();
        CameraState s = cam.state();
        double newPitch = Math.max(-90, Math.min(-5, s.pitch() + dPitch));
        double newHeading = s.heading() + dHeading;
        Optional<GeoPoint> target = cam.pickEllipsoid(cam.width() / 2.0, cam.height() / 2.0);
        if (target.isEmpty()) {
            apply(s.withOrientation(newHeading, newPitch));
            return;
        }
        double[] t = Ecef.fromGeodetic(target.get().latitude(), target.get().longitude(), 0);
        double[] e = cam.eye();
        double dist = Math.sqrt(sq(e[0] - t[0]) + sq(e[1] - t[1]) + sq(e[2] - t[2]));
        // place the eye back along the new view direction, in the target's local frame
        double lat = Math.toRadians(target.get().latitude());
        double lon = Math.toRadians(target.get().longitude());
        double[] east = {-Math.sin(lon), Math.cos(lon), 0};
        double[] north = {-Math.sin(lat) * Math.cos(lon), -Math.sin(lat) * Math.sin(lon), Math.cos(lat)};
        double[] up = {Math.cos(lat) * Math.cos(lon), Math.cos(lat) * Math.sin(lon), Math.sin(lat)};
        double h = Math.toRadians(newHeading);
        double p = Math.toRadians(newPitch);
        double[] dir = new double[3];
        for (int i = 0; i < 3; i++) {
            dir[i] = Math.cos(p) * (Math.sin(h) * east[i] + Math.cos(h) * north[i]) + Math.sin(p) * up[i];
        }
        GeoPoint eye = Ecef.toGeodetic(t[0] - dir[0] * dist, t[1] - dir[1] * dist, t[2] - dir[2] * dist);
        apply(new CameraState(eye.latitude(), eye.longitude(), Math.max(CameraState.MIN_HEIGHT, eye.heightHae()),
            newHeading, newPitch, s.fovY()));
    }

    public void resetHeading() {
        CameraState s = state();
        flyTo(new CameraState(s.latitude(), s.longitude(), s.height(), 0, s.pitch(), s.fovY()), 500);
    }

    public void resetTilt() {
        CameraState s = state();
        flyTo(new CameraState(s.latitude(), s.longitude(), s.height(), s.heading(), -90, s.fovY()), 500);
    }

    public void lookAt(GeoPoint p, double height) {
        CameraState s = state();
        flyTo(new CameraState(p.latitude(), p.longitude(), height, s.heading(), -90, s.fovY()), 1200);
    }

    /** Animates in log height, so long jumps rise and fall instead of crawling. */
    public void flyTo(CameraState target, int millis) {
        stopFlight();
        CameraState from = state();
        long start = System.nanoTime();
        double dLon = GeoPoint.normalizeLongitude(target.longitude() - from.longitude());
        double dHeading = ((target.heading() - from.heading() + 540) % 360) - 180;
        flight = new Timer(15, e -> {
            double t = Math.min(1, (System.nanoTime() - start) / 1e6 / millis);
            double k = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            double logH = Math.log(from.height()) + (Math.log(target.height()) - Math.log(from.height())) * k;
            apply(new CameraState(
                from.latitude() + (target.latitude() - from.latitude()) * k,
                from.longitude() + dLon * k,
                Math.exp(logH),
                from.heading() + dHeading * k,
                from.pitch() + (target.pitch() - from.pitch()) * k,
                from.fovY()));
            if (t >= 1) {
                stopFlight();
            }
        });
        flight.start();
    }

    private void stopFlight() {
        if (flight != null) {
            flight.stop();
            flight = null;
        }
    }

    private void apply(CameraState s) {
        view.setCamera(s);
        moved.forEach(l -> l.accept(s));
    }

    private static double clampHeight(double h) {
        return Math.max(CameraState.MIN_HEIGHT * 5, Math.min(CameraState.MAX_HEIGHT / 2, h));
    }

    private static double sq(double v) {
        return v * v;
    }
}
