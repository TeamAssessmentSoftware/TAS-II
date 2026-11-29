package sa.app.model;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.geo.GeoPoint;

/** Shapes and measure lines shared by every globe. */
public final class Drawings {

    public enum Kind { POLYLINE, POLYGON, RECTANGLE, SQUARE, CIRCLE, ELLIPSE, ARROW, LABEL, MEASURE, RANGE_RING, BULLSEYE }

    /** One drawing and its defining points. */
    public record Shape(String uid, Kind kind, String title, List<GeoPoint> points, Color color, boolean mine) {
        public Shape {
            points = List.copyOf(points);
        }

        public boolean closed() {
            return kind == Kind.POLYGON || kind == Kind.RECTANGLE || kind == Kind.SQUARE;
        }
    }

    /** Live Bloodhound line between two items, starting at our position when from is null. */
    public record Bloodhound(String fromUid, String toUid) {
    }

    private final Map<String, Shape> shapes = new LinkedHashMap<>();
    private Bloodhound bloodhound;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    /** Breadcrumb trails drawn with the other drawings. */
    public final Tracks tracks = new Tracks();

    /** Recorded positions and the moment being replayed. */
    public final Playback playback = new Playback();

    public Drawings() {
        tracks.addListener(this::fire);
        playback.addListener(this::fire);
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public Shape add(Kind kind, String title, List<GeoPoint> points, Color color) {
        Shape s = new Shape(UUID.randomUUID().toString(), kind, title, points, color, true);
        put(s);
        return s;
    }

    public void put(Shape s) {
        shapes.put(s.uid(), s);
        fire();
    }

    public void remove(String uid) {
        if (shapes.remove(uid) != null) {
            fire();
        }
    }

    public void clear(Kind kind) {
        if (shapes.values().removeIf(s -> s.kind() == kind)) {
            fire();
        }
    }

    /** Removes every drawing and stops Bloodhound. */
    public void clear() {
        shapes.clear();
        bloodhound = null;
        fire();
    }

    /** Starts Bloodhound, or stops it when given null. */
    public void setBloodhound(Bloodhound b) {
        bloodhound = b;
        fire();
    }

    public java.util.Optional<Bloodhound> bloodhound() {
        return java.util.Optional.ofNullable(bloodhound);
    }

    public List<Shape> all() {
        return Collections.unmodifiableList(new ArrayList<>(shapes.values()));
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
