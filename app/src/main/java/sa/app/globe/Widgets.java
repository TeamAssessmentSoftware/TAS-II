package sa.app.globe;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** The map widgets TAKX lists under Maps ▸ Map Widgets, shown on every globe. EDT only. */
public final class Widgets {

    public enum Widget {
        COMPASS("Compass"),
        MAP_SCALE("Map Scale"),
        NAVIGATION("Navigation"),
        POSITION_OVERLAY("Position Overlay"),
        SELF_LOCATION("Self Location"),
        CURSOR_READOUT("Cursor Location");

        private final String label;

        Widget(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Set<Widget> ON = EnumSet.allOf(Widget.class);
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private Widgets() {
    }

    public static boolean on(Widget w) {
        return ON.contains(w);
    }

    public static void set(Widget w, boolean on) {
        if (on ? ON.add(w) : ON.remove(w)) {
            LISTENERS.forEach(Runnable::run);
        }
    }

    public static void addListener(Runnable r) {
        LISTENERS.add(r);
    }
}
