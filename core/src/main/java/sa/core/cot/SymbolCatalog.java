package sa.core.cot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The 2525 symbol tree a user picks point types from, read from the bundled catalog. */
public final class SymbolCatalog {

    /** One entry with its children, where code is empty for a heading. */
    public record Node(String label, String code, List<Node> children) {

        /** The CoT type for an affiliation, or null for a heading. */
        public String cotType(Affiliation a) {
            return code.isEmpty() ? null : "a-" + a.code() + "-" + code;
        }

        /** The battle dimension letter, or empty for a heading. */
        public String dimension() {
            return code.isEmpty() ? "" : code.substring(0, 1);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private SymbolCatalog() {
    }

    /** Reads the bundled 2525C catalog. */
    public static List<Node> load() {
        try (InputStream in = SymbolCatalog.class.getResourceAsStream("symbols-2525c.txt")) {
            if (in == null) {
                throw new IllegalStateException("The symbol catalog is missing from the build");
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads an indented catalog where each line is a label with an optional code after a bar. */
    public static List<Node> parse(String text) {
        List<Node> roots = new ArrayList<>();
        List<List<Node>> stack = new ArrayList<>();
        stack.add(roots);
        try (BufferedReader r = new BufferedReader(new java.io.StringReader(text))) {
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                int indent = 0;
                while (indent < line.length() && line.charAt(indent) == ' ') {
                    indent++;
                }
                int level = indent / 2;
                if (level >= stack.size()) {
                    throw new IllegalArgumentException("Indented too far: " + line.strip());
                }
                String body = line.strip();
                int bar = body.indexOf('|');
                Node n = new Node(bar < 0 ? body : body.substring(0, bar), bar < 0 ? "" : body.substring(bar + 1),
                    new ArrayList<>());
                while (stack.size() > level + 1) {
                    stack.remove(stack.size() - 1);
                }
                stack.get(level).add(n);
                stack.add(n.children());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return roots;
    }

    /** Entries with a code whose label contains the text and whose dimension matches, in tree order. */
    public static List<Node> search(List<Node> roots, String text, String dimension) {
        List<Node> out = new ArrayList<>();
        String q = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        walk(roots, n -> {
            if (!n.code().isEmpty() && (q.isEmpty() || n.label().toLowerCase(Locale.ROOT).contains(q))
                && (dimension == null || dimension.isEmpty() || n.dimension().equals(dimension))) {
                out.add(n);
            }
        });
        return out;
    }

    private static void walk(List<Node> nodes, java.util.function.Consumer<Node> visit) {
        for (Node n : nodes) {
            visit.accept(n);
            walk(n.children(), visit);
        }
    }
}
