package sa.app.ui;

import com.formdev.flatlaf.extras.FlatSVGIcon;
import java.awt.Color;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.Icon;

/** Material Symbols icons from resources, tinted to the theme. */
public final class Icons {

    private static final Map<String, FlatSVGIcon> CACHE = new ConcurrentHashMap<>();

    private Icons() {
    }

    public static Icon get(String name, int size) {
        return get(name, size, Theme.palette().icon());
    }

    public static Icon get(String name, int size, Color color) {
        String key = name + "/" + size + "/" + color.getRGB();
        return CACHE.computeIfAbsent(key, k -> {
            FlatSVGIcon icon = new FlatSVGIcon("sa/app/icons/" + name + ".svg", size, size);
            icon.setColorFilter(new FlatSVGIcon.ColorFilter(c -> color));
            return icon;
        });
    }

    public static void clear() {
        CACHE.clear();
    }
}
