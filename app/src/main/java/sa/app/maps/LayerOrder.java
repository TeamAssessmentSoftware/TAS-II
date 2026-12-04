package sa.app.maps;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Top-first order of the imagery rows in the Maps pane, which is also their draw order. */
public final class LayerOrder {

    private LayerOrder() {
    }

    /** The saved order of known keys, with keys it lacks placed after their neighbor in the default order. */
    public static List<String> merge(List<String> saved, List<String> defaults) {
        Set<String> known = new LinkedHashSet<>(defaults);
        List<String> out = new ArrayList<>();
        for (String k : saved) {
            if (known.contains(k) && !out.contains(k)) {
                out.add(k);
            }
        }
        String previous = null;
        for (String k : known) {
            if (!out.contains(k)) {
                out.add(previous == null ? 0 : out.indexOf(previous) + 1, k);
            }
            previous = k;
        }
        return out;
    }

    /** The order with key moved to just before or just after target. */
    public static List<String> move(List<String> order, String key, String target, boolean after) {
        List<String> out = new ArrayList<>(order);
        if (key.equals(target) || !out.contains(key) || !out.contains(target)) {
            return out;
        }
        out.remove(key);
        int at = out.indexOf(target) + (after ? 1 : 0);
        out.add(at, key);
        return out;
    }

    /** Reads an order saved as a JSON list, or nothing when the text is not one. */
    public static List<String> decode(String text) {
        try {
            String[] keys = text == null || text.isBlank() ? null : new Gson().fromJson(text, String[].class);
            return keys == null ? List.of() : Arrays.stream(keys).filter(k -> k != null && !k.isEmpty()).toList();
        } catch (JsonParseException e) {
            return List.of();
        }
    }

    public static String encode(List<String> order) {
        return new Gson().toJson(order);
    }
}
