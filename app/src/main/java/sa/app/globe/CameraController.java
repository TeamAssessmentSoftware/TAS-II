package sa.app.globe;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.Timer;
import sa.core.geo.GeoPoint;
import sa.engine.Camera;
import sa.engine.CameraState;
import sa.engine.GlobeView;

/** The only writer of a globe's camera. */
public final class CameraController {

    private final GlobeView view;
    private final List<Consumer<CameraState>> moved = new CopyOnWriteArrayList<>();
    // Zoom limits for the wheel and zoom buttons.
    private static final double MIN_ZOOM_HEIGHT = CameraState.MIN_HEIGHT * 5;
    private static final double MAX_ZOOM_HEIGHT = CameraState.MAX_HEIGHT / 2;
    private Timer flight;
    // Minimum eye height above terrain, in meters.
    private static final double CLEARANCE = 30;
    private Ground ground;
    // Ground height last seen under the eye, used while heights for a new place load.
    private double lastGround = Double.NaN;
    private boolean locked;

    public CameraController(GlobeView view) {
        this.view = view;
    }

    /** Applies the current view again, so it rises above terrain whose heights just arrived. */
    public void refresh() {
        apply(view.camera());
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

    /** Jumps to a camera state without animation. */
    public void set(CameraState s) {
        stopFlight();
        apply(s);
    }

    /** Pans so the ground under one point moves to another. */
    public void pan(double fromX, double fromY, double toX, double toY) {
        if (locked) {
            return;
        }
        stopFlight();
        CameraMath.pan(view.currentCamera(), fromX, fromY, toX, toY, ground).ifPresent(this::apply);
    }

    /** Zooms toward the pointer, where a factor below 1 zooms in. */
    public void zoom(double factor, double atX, double atY) {
        if (locked) {
            return;
        }
        stopFlight();
        Camera cam = view.currentCamera();
        CameraState s = cam.state();
        apply(s.height() < 5_000_000
            ? CameraMath.zoom(cam, factor, atX, atY, MIN_ZOOM_HEIGHT, MAX_ZOOM_HEIGHT, ground)
            : s.withHeight(Math.max(MIN_ZOOM_HEIGHT, Math.min(MAX_ZOOM_HEIGHT, s.height() * factor))));
    }

    /** Turns and tilts around the ground point at the center of the view. */
    public void orbit(double dHeading, double dPitch) {
        if (locked) {
            return;
        }
        stopFlight();
        apply(CameraMath.orbit(view.currentCamera(), dHeading, dPitch, null, ground));
    }

    /** Tilts to a pitch around the center of the view. */
    public void tiltTo(double pitch) {
        if (locked) {
            return;
        }
        stopFlight();
        apply(CameraMath.orbit(view.currentCamera(), 0, 0, pitch, ground));
    }

    /** Turns the view back to north up. */
    public void resetHeading() {
        swing(0.0, null);
    }

    /** Tilts the view back to straight down. */
    public void resetTilt() {
        swing(null, -90.0);
    }

    /** Resets heading and tilt together. */
    public void resetHeadingAndTilt() {
        swing(0.0, -90.0);
    }

    // Animates a turn and tilt around the center of the view.
    private void swing(Double heading, Double pitch) {
        Camera cam = view.currentCamera();
        CameraState s = cam.state();
        var pivot = CameraMath.pivot(cam, ground);
        if (pivot.isEmpty()) {
            flyTo(new CameraState(s.latitude(), s.longitude(), s.height(), heading != null ? heading : s.heading(),
                pitch != null ? pitch : s.pitch(), s.fovY()), 500);
            return;
        }
        CameraMath.Pivot p = pivot.get();
        double dHeading = heading == null ? 0 : ((heading - p.heading() + 540) % 360) - 180;
        double toPitch = pitch == null ? p.pitch() : pitch;
        stopFlight();
        long start = System.nanoTime();
        flight = new Timer(15, e -> {
            double t = Math.min(1, (System.nanoTime() - start) / 1e6 / 500);
            double k = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
            apply(CameraMath.around(p, p.heading() + dHeading * k, p.pitch() + (toPitch - p.pitch()) * k, s.fovY()));
            if (t >= 1) {
                stopFlight();
            }
        });
        flight.start();
    }

    public void lookAt(GeoPoint p, double height) {
        CameraState s = state();
        flyTo(new CameraState(p.latitude(), p.longitude(), height, s.heading(), -90, s.fovY()), 1200);
    }

    /** Flies to a camera state, animating height on a log scale. */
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

    /** Ground height at a point in meters, or NaN when unknown. */
    public interface Ground {
        double at(double lat, double lon);
    }

    /** Sets the ground height source that keeps the eye above terrain. */
    public void setGround(Ground ground) {
        this.ground = ground;
    }

    private void apply(CameraState wanted) {
        // Never let the eye go underground.
        CameraState s = wanted;
        if (ground != null) {
            double g = ground.at(s.latitude(), s.longitude());
            if (Double.isNaN(g)) {
                g = lastGround;
            } else {
                lastGround = g;
            }
            view.setGround(Double.isNaN(g) ? 0 : g);
            if (!Double.isNaN(g) && s.height() < g + CLEARANCE) {
                s = s.withHeight(g + CLEARANCE);
            }
        }
        CameraState applied = s;
        view.setCamera(applied);
        moved.forEach(l -> l.accept(applied));
    }

}
