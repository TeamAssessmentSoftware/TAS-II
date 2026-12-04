package sa.app.globe;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.core.cot.CotBuilders;
import sa.core.cot.TakGraphics;
import sa.core.geo.GeoPoint;
import sa.core.geo.Geodesy;

/** Drag handles that reshape or turn one of our drawn shapes, as TAKX's Editable and Orientable wedges do. */
public final class ShapeEditing {

    private ShapeEditing() {
    }

    /** Shows handles on a shape, its corners or radius to reshape it, or a turning handle to rotate it. */
    public static void edit(AppContext app, MapItem item, GlobePane g, boolean turn) {
        TakGraphics.Shape start = item.shape().orElse(null);
        if (start == null) {
            return;
        }
        List<GeoPoint> handles = turn ? turnHandles(start) : editHandles(start);
        if (handles.size() < 2) {
            app.notify(item.title() + " has nothing to drag");
            return;
        }
        String uid = item.uid();
        String prompt = turn ? "Drag the outer handle to turn " + item.title() + ". Esc when done."
            : "Drag a handle to reshape " + item.title() + ", or inside it to move it. Esc when done.";
        GlobePane.HandleEditor editor = new GlobePane.HandleEditor() {
            @Override
            public void moved(List<GeoPoint> now) {
                apply(app, uid, start, handles, now, turn);
            }

            @Override
            public void released(List<GeoPoint> now) {
                apply(app, uid, start, handles, now, turn);
            }
        };
        g.editHandles(prompt, handles, editor, null);
    }

    // Puts the shape back in the store reshaped to where its handles are now.
    private static void apply(AppContext app, String uid, TakGraphics.Shape start, List<GeoPoint> before,
                              List<GeoPoint> now, boolean turn) {
        TakGraphics.Shape changed = turn ? turned(start, before, now) : reshaped(start, now);
        if (changed == null) {
            return;
        }
        app.store.get(uid).ifPresent(item -> app.store.put(MapItem.from(CotBuilders.shape(uid, changed, item.title(),
            app.comms.identity(), Instant.now()), MapItem.Origin.MINE)));
    }

    // Corner points for line shapes, or the center and a point on the edge for round ones.
    static List<GeoPoint> editHandles(TakGraphics.Shape s) {
        if (!s.lines().isEmpty()) {
            return open(s.lines().get(0));
        }
        if (!s.rings().isEmpty()) {
            TakGraphics.Ring r = s.rings().get(0);
            double toward = Math.abs(r.alongMeters() - r.acrossMeters()) < 1e-6 ? 90 : r.bearingDegrees();
            return List.of(s.center(), Geodesy.direct(s.center(), toward, r.alongMeters()));
        }
        return List.of();
    }

    // The center and a handle above the shape's outer edge in its current direction.
    static List<GeoPoint> turnHandles(TakGraphics.Shape s) {
        double reach = 0;
        if (!s.lines().isEmpty()) {
            for (GeoPoint p : s.lines().get(0)) {
                reach = Math.max(reach, Geodesy.inverse(s.center(), p).distanceMeters());
            }
        } else if (!s.rings().isEmpty()) {
            reach = Math.max(s.rings().get(0).alongMeters(), s.rings().get(0).acrossMeters());
        }
        if (!(reach > 0)) {
            return List.of();
        }
        double bearing = s.rings().isEmpty() ? 0 : s.rings().get(0).bearingDegrees();
        return List.of(s.center(), Geodesy.direct(s.center(), bearing, reach * 1.25));
    }

    // The shape with its corners or radius taken from the dragged handles.
    static TakGraphics.Shape reshaped(TakGraphics.Shape s, List<GeoPoint> now) {
        if (!s.lines().isEmpty()) {
            List<GeoPoint> line = new ArrayList<>(now);
            List<GeoPoint> was = s.lines().get(0);
            if (was.size() > 1 && was.get(0).equals(was.get(was.size() - 1))) {
                line.add(line.get(0));
            }
            return copy(s, centerOf(now), List.of(line), s.rings());
        }
        if (s.rings().isEmpty() || now.size() < 2) {
            return null;
        }
        TakGraphics.Ring r = s.rings().get(0);
        double along = Geodesy.inverse(now.get(0), now.get(1)).distanceMeters();
        if (!(along > 0)) {
            return null;
        }
        double across = r.alongMeters() > 0 ? r.acrossMeters() * along / r.alongMeters() : along;
        return copy(s, now.get(0), s.lines(), List.of(new TakGraphics.Ring(along, across, r.bearingDegrees())));
    }

    // The shape turned by how far the outer handle moved around the center.
    static TakGraphics.Shape turned(TakGraphics.Shape s, List<GeoPoint> before, List<GeoPoint> now) {
        if (now.size() < 2) {
            return null;
        }
        GeoPoint center = now.get(0);
        double delta = Geodesy.inverse(center, now.get(1)).initialBearing()
            - Geodesy.inverse(before.get(0), before.get(1)).initialBearing();
        if (!s.lines().isEmpty()) {
            List<GeoPoint> line = new ArrayList<>();
            for (GeoPoint p : s.lines().get(0)) {
                Geodesy.Inverse r = Geodesy.inverse(s.center(), p);
                line.add(Geodesy.direct(center, r.initialBearing() + delta, r.distanceMeters()));
            }
            return copy(s, center, List.of(line), s.rings());
        }
        TakGraphics.Ring r = s.rings().get(0);
        return copy(s, center, s.lines(), List.of(new TakGraphics.Ring(r.alongMeters(), r.acrossMeters(),
            Geodesy.normalizeBearing(r.bearingDegrees() + delta))));
    }

    private static TakGraphics.Shape copy(TakGraphics.Shape s, GeoPoint center, List<List<GeoPoint>> lines,
                                          List<TakGraphics.Ring> rings) {
        return new TakGraphics.Shape(s.kind(), center, lines, rings, s.strokeArgb(), s.strokeWeight(), s.strokeStyle(),
            s.fillArgb(), s.labelsOn());
    }

    // A ring's points without the closing copy of the first one.
    private static List<GeoPoint> open(List<GeoPoint> ring) {
        if (ring.size() > 1 && ring.get(0).equals(ring.get(ring.size() - 1))) {
            return List.copyOf(ring.subList(0, ring.size() - 1));
        }
        return List.copyOf(ring);
    }

    private static GeoPoint centerOf(List<GeoPoint> pts) {
        return DrawnShapes.middle(pts);
    }
}
