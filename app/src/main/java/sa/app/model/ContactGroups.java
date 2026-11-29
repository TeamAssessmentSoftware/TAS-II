package sa.app.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Custom contact groups the user makes in the Contacts pane, stored one per line. */
public final class ContactGroups {

    /** A named group of contact uids. */
    public record Group(String name, List<String> members) {
        public Group {
            name = clean(name);
            members = List.copyOf(new LinkedHashSet<>(members));
        }
    }

    private ContactGroups() {
    }

    public static List<Group> parse(String text) {
        List<Group> out = new ArrayList<>();
        Set<String> names = new java.util.HashSet<>();
        for (String line : text == null ? new String[0] : text.split("\n")) {
            int tab = line.indexOf('\t');
            String name = clean(tab < 0 ? line : line.substring(0, tab));
            if (name.isEmpty() || !names.add(name)) {
                continue;
            }
            List<String> members = new ArrayList<>();
            if (tab >= 0) {
                for (String uid : line.substring(tab + 1).split(",")) {
                    if (!uid.isBlank()) {
                        members.add(uid.strip());
                    }
                }
            }
            out.add(new Group(name, members));
        }
        return out;
    }

    public static String format(List<Group> groups) {
        StringBuilder sb = new StringBuilder();
        for (Group g : groups) {
            sb.append(g.name()).append('\t').append(String.join(",", g.members())).append('\n');
        }
        return sb.toString().strip();
    }

    // Group names stay on one line and never hold the field separator.
    private static String clean(String name) {
        return name == null ? "" : name.replaceAll("[\\t\\r\\n,]", " ").strip();
    }
}
