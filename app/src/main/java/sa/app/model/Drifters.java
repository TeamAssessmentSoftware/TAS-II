package sa.app.model;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.swing.Timer;
import sa.core.cot.CotEvent;
import sa.core.cot.TakRoutes;
import sa.core.cot.XmlElement;
import sa.core.geo.Drift;
import sa.core.geo.GeoPoint;

/** Map items set drifting on a heading or along a route at a set speed, to estimate where they are now. */
public final class Drifters {

    public enum State { WAITING, MOVING, PAUSED, STOPPED }

    /** Speed units offered when setting a drifter up. */
    public enum Unit {
        KMH("km/h", 1 / 3.6), KNOTS("kts", 1852.0 / 3600), MPH("mph", 1609.344 / 3600), MPS("m/s", 1);

        public final String label;
        public final double metersPerSecond;

        Unit(String label, double metersPerSecond) {
            this.label = label;
            this.metersPerSecond = metersPerSecond;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** How an item drifts, with a null route when it keeps a heading. */
    public record Setup(double speed, Unit unit, double heading, String routeUid, int delaySeconds) {
        public Setup {
            if (!(speed >= 0) || delaySeconds < 0) {
                throw new IllegalArgumentException("speed and delay cannot be negative");
            }
        }

        public double metersPerSecond() {
            return speed * unit.metersPerSecond;
        }
    }

    /** One drifting item, where it started and how far along it is. */
    public static final class Drifter {
        private final String uid;
        private Setup setup;
        private GeoPoint start;
        private Instant startAt;
        private Instant last;
        private int next;
        private State state;

        private Drifter(String uid) {
            this.uid = uid;
        }

        public String uid() {
            return uid;
        }

        public Setup setup() {
            return setup;
        }

        public State state() {
            return state;
        }

        public Instant startAt() {
            return startAt;
        }
    }

    private final MapItemStore store;
    private final Map<String, Drifter> drifters = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final Timer timer = new Timer(1000, e -> step(Instant.now()));

    public Drifters(MapItemStore store) {
        this.store = store;
        store.addListener((item, removed) -> {
            if (removed && drifters.keySet().removeIf(uid -> store.get(uid).isEmpty())) {
                fire();
            }
        });
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public List<Drifter> all() {
        return new ArrayList<>(drifters.values());
    }

    public Optional<Drifter> get(String uid) {
        return Optional.ofNullable(drifters.get(uid));
    }

    /** Sets an item drifting from where it is now, or changes how it drifts. */
    public void set(String uid, Setup setup, Instant now) {
        MapItem item = store.get(uid).orElseThrow(() -> new IllegalArgumentException("no item " + uid));
        Drifter d = drifters.computeIfAbsent(uid, Drifter::new);
        d.setup = setup;
        d.start = item.position();
        d.next = 0;
        begin(d, now);
        timer.start();
        fire();
    }

    public void pause(String uid) {
        get(uid).filter(d -> d.state == State.WAITING || d.state == State.MOVING).ifPresent(d -> {
            d.state = State.PAUSED;
            fire();
        });
    }

    public void resume(String uid, Instant now) {
        get(uid).filter(d -> d.state == State.PAUSED).ifPresent(d -> {
            d.state = now.isBefore(d.startAt) ? State.WAITING : State.MOVING;
            d.last = now.isBefore(d.startAt) ? d.startAt : now;
            fire();
        });
    }

    /** Puts an item back where it started drifting and starts it again after its delay. */
    public void reset(String uid, Instant now) {
        get(uid).ifPresent(d -> store.get(uid).ifPresent(item -> {
            store.put(MapItem.from(moved(item, d.start, Double.NaN, 0, now), item.origin()));
            boolean paused = d.state == State.PAUSED;
            d.next = 0;
            begin(d, now);
            if (paused) {
                d.state = State.PAUSED;
            }
            fire();
        }));
    }

    public void remove(String uid) {
        if (drifters.remove(uid) != null) {
            fire();
        }
    }

    /** Moves every drifter that is not paused or stopped as if the given time had passed. */
    public void advance(Duration time, Instant now) {
        for (Drifter d : all()) {
            if (d.state == State.WAITING || d.state == State.MOVING) {
                move(d, time.toMillis() / 1000.0, now);
            }
        }
        fire();
    }

    /** Moves each moving drifter by the time since its last step. */
    void step(Instant now) {
        boolean changed = false;
        for (Drifter d : all()) {
            if (d.state == State.WAITING && !now.isBefore(d.startAt)) {
                d.state = State.MOVING;
                d.last = d.startAt;
                changed = true;
            }
            if (d.state == State.MOVING) {
                double seconds = Duration.between(d.last, now).toMillis() / 1000.0;
                d.last = now;
                if (seconds > 0) {
                    changed |= move(d, seconds, now);
                }
            }
        }
        if (drifters.values().stream().noneMatch(d -> d.state == State.WAITING || d.state == State.MOVING)) {
            timer.stop();
        }
        if (changed) {
            fire();
        }
    }

    /** Describes how a drifter moves, such as 045°T or the route's name. */
    public String movement(Drifter d) {
        if (d.setup.routeUid() == null) {
            return String.format(Locale.ROOT, "%03.0f°T", d.setup.heading());
        }
        return "Route " + store.get(d.setup.routeUid()).map(MapItem::title).orElse("(removed)");
    }

    private void begin(Drifter d, Instant now) {
        d.startAt = now.plusSeconds(d.setup.delaySeconds());
        d.last = d.startAt;
        d.state = d.setup.delaySeconds() > 0 ? State.WAITING : State.MOVING;
    }

    // Moves one drifter's item, and returns whether anything changed.
    private boolean move(Drifter d, double seconds, Instant now) {
        MapItem item = store.get(d.uid).orElse(null);
        if (item == null || item.position() == null || item.lastEvent() == null) {
            drifters.remove(d.uid);
            return true;
        }
        double meters = d.setup.metersPerSecond() * seconds;
        Drift.Step s;
        if (d.setup.routeUid() != null) {
            List<GeoPoint> route = store.get(d.setup.routeUid()).flatMap(r -> TakRoutes.read(r.lastEvent()))
                .map(r -> r.points().stream().map(TakRoutes.Point::at).toList()).orElse(List.of());
            if (route.isEmpty()) {
                d.state = State.STOPPED;
                return true;
            }
            s = Drift.route(item.position(), route, d.next, meters);
            d.next = s.next();
        } else {
            s = Drift.heading(item.position(), d.setup.heading(), meters);
        }
        if (s.stopped()) {
            d.state = State.STOPPED;
        }
        store.put(MapItem.from(moved(item, s.at(), s.course(), s.stopped() ? 0 : d.setup.metersPerSecond(), now),
            item.origin()));
        return true;
    }

    // The item's event at a new place with its course and speed, keeping a received item's report times.
    private static CotEvent moved(MapItem item, GeoPoint at, double course, double speed, Instant now) {
        CotEvent e = item.lastEvent();
        List<XmlElement> children = new ArrayList<>(e.detail().children());
        children.removeIf(c -> c.name().equals("track"));
        if (!Double.isNaN(course)) {
            children.add(XmlElement.of("track", Map.of("course", String.format(Locale.ROOT, "%.1f", course),
                "speed", String.format(Locale.ROOT, "%.2f", speed))));
        }
        XmlElement detail = new XmlElement(e.detail().name(), e.detail().attributes(), children, e.detail().text());
        boolean mine = item.origin() == MapItem.Origin.MINE;
        Instant stale = mine && e.stale().isBefore(now) ? now.plus(Duration.ofMinutes(5)) : e.stale();
        return new CotEvent(e.uid(), e.type(), e.how(), mine ? now : e.time(), mine ? now : e.start(), stale,
            at.latitude(), at.longitude(), e.hae(), e.ce(), e.le(), detail, e.access(), e.qos(), e.opex());
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }
}
