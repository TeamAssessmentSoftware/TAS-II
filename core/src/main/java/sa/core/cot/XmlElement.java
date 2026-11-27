package sa.core.cot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A small immutable XML element, used for CoT detail so unknown content round-trips untouched.
 */
public record XmlElement(String name, Map<String, String> attributes, List<XmlElement> children, String text) {

    public XmlElement {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("element needs a name");
        }
        attributes = Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
        children = List.copyOf(children);
        text = text == null ? "" : text;
    }

    public static XmlElement of(String name, Map<String, String> attributes) {
        return new XmlElement(name, attributes, List.of(), "");
    }

    public String attr(String key) {
        return attributes.get(key);
    }

    public Optional<XmlElement> child(String childName) {
        return children.stream().filter(c -> c.name.equals(childName)).findFirst();
    }

    public XmlElement withChild(XmlElement child) {
        List<XmlElement> next = new ArrayList<>(children);
        next.removeIf(c -> c.name.equals(child.name));
        next.add(child);
        return new XmlElement(name, attributes, next, text);
    }

    public void writeTo(StringBuilder out) {
        out.append('<').append(name);
        for (Map.Entry<String, String> a : attributes.entrySet()) {
            out.append(' ').append(a.getKey()).append("=\"");
            escape(a.getValue(), true, out);
            out.append('"');
        }
        if (children.isEmpty() && text.isEmpty()) {
            out.append("/>");
            return;
        }
        out.append('>');
        escape(text, false, out);
        for (XmlElement c : children) {
            c.writeTo(out);
        }
        out.append("</").append(name).append('>');
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        writeTo(sb);
        return sb.toString();
    }

    static void escape(String s, boolean attribute, StringBuilder out) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append(attribute ? "&quot;" : "\"");
                case '\n' -> out.append(attribute ? "&#10;" : "\n");
                case '\r' -> out.append("&#13;");
                case '\t' -> out.append(attribute ? "&#9;" : "\t");
                default -> {
                    // XML 1.0 cannot carry other control characters at all
                    if (c >= 0x20 || c == '\t') {
                        out.append(c);
                    }
                }
            }
        }
    }
}
