package sa.app.globe;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javax.swing.Timer;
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
    // the wheel and zoom buttons stop 10 m above the ground and at half the farthest the camera can be
    private static final double MIN_ZOOM_HEIGHT = CameraState.MIN_HEIGHT * 5;
    private static final double MAX_ZOOM_HEIGHT = CameraState.MAX_HEIGHT / 2;
    private Timer flight;
    // the least the eye stays above the ground over terrain, in metres
    private static final double CLEARANCE = 30;
    private Ground ground;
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
        CameraMath.pan(view.currentCamera(), fromX, fromY, toX, toY).ifPresent(this::apply);
    }

    /** factor below 1 zooms in, toward the pixel under the pointer; from very high up it only changes height. */
    public void zoom(double factor, double atX, double atY) {
        if (locked) {
            return;
        }
        stopFlight();
        Camera cam = view.currentCamera();
        CameraState s = cam.state();
        apply(s.height() < 5_000_000
            ? CameraMath.zoom(cam, factor, atX, atY, MIN_ZOOM_HEIGHT, MAX_ZOOM_HEIGHT)
            : s.withHeight(Math.max(MIN_ZOOM_HEIGHT, Math.min(MAX_ZOOM_HEIGHT, s.height() * factor))));
    }

    /** Turns and tilts around the ground point at the centre of the view. */
    public void orbit(double dHeading, double dPitch) {
        if (locked) {
            return;
        }
        stopFlight();
        apply(CameraMath.orbit(view.currentCamera(), dHeading, dPitch, null));
    }

    /** The tilt slider: tilts to {@code pitch} around the ground point at the centre of the view. */
    public void tiltTo(double pitch) {
        if (locked) {
            return;
        }
        stopFlight();
        apply(CameraMath.orbit(view.currentCamera(), 0, 0, pitch));
    }

    /** The compass and View ▸ Default Heading: north up, turning around the centre of the view. */
    public void resetHeading() {
        swing(0.0, null);
    }

    /** The tilt dial and View ▸ Default Tilt: straight down onto the centre of the view. */
    public void resetTilt() {
        swing(null, -90.0);
    }

    /** View ▸ Default Heading and Tilt. */
    public void resetHeadingAndTilt() {
        swing(0.0, -90.0);
    }

    // turns and tilts around the centre of the view over half a second, so the place in the middle stays there;
    // looking past the horizon there is no centre, so it turns where the eye is
    private void swing(Double heading, Double pitch) {
        Camera cam = view.currentCamera();
        CameraState s = cam.state();
        var pivot = CameraMath.pivot(cam);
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

    /** Ground height at a point, in metres, or NaN where it is not known yet. */
    public interface Ground {
        double at(double lat, double lon);
    }

    /** Over 3D terrain, keeps the eye above the ground under it; MainFrame passes the elevation tiles. */
    public void setGround(Ground ground) {
        this.ground = ground;
    }

    private void apply(CameraState wanted) {
        // zooming into a valley or past a ridge must never take the eye underground
        CameraState s = wanted;
        if (ground != null) {
            double g = ground.at(s.latitude(), s.longitude());
            if (!Double.isNaN(g) && s.height() < g + CLEARANCE) {
                s = s.withHeight(g + CLEARANCE);
            }
        }
        CameraState applied = s;
        view.setCamera(applied);
        moved.forEach(l -> l.accept(applied));
    }

}
