package sa.app.globe;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** Map widget settings shared by every globe. */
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

    /** Extra Tools drawn over the globe. */
    public enum Tool {
        ATMOSPHERE("Atmosphere"),
        BORDERS("Borders"),
        PLACE_NAMES("Place Names"),
        GARS_GRID("GARS Grid"),
        LAT_LON_GRID("Lat/Lon Grid"),
        MGRS_GRID("MGRS Grid");

        private final String label;

        Tool(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Set<Widget> ON = EnumSet.allOf(Widget.class);
    private static final Set<Tool> TOOLS = EnumSet.of(Tool.ATMOSPHERE, Tool.BORDERS, Tool.PLACE_NAMES);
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

    public static boolean on(Tool t) {
        return TOOLS.contains(t);
    }

    public static void set(Tool t, boolean on) {
        if (on ? TOOLS.add(t) : TOOLS.remove(t)) {
            LISTENERS.forEach(Runnable::run);
        }
    }

    public static void addListener(Runnable r) {
        LISTENERS.add(r);
    }
}
