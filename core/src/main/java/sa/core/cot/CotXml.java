package sa.core.cot;

import java.io.StringReader;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Reads and writes CoT XML. DTDs and external entities are refused, since this parses network input. */
public final class CotXml {

    public static final String HEADER = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";

    // millisecond precision with a Z, the form every TAK client writes
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
        .withZone(java.time.ZoneOffset.UTC);

    private static final XMLInputFactory FACTORY = createFactory();

    private CotXml() {
    }

    private static XMLInputFactory createFactory() {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, true);
        f.setProperty(XMLInputFactory.IS_COALESCING, true);
        return f;
    }

    public static CotEvent parse(String xml) {
        XMLStreamReader r = null;
        try {
            synchronized (FACTORY) {
                r = FACTORY.createXMLStreamReader(new StringReader(xml));
            }
            while (r.hasNext() && r.next() != XMLStreamConstants.START_ELEMENT) {
                // skip prolog
            }
            if (!r.isStartElement() || !"event".equals(r.getLocalName())) {
                throw new CotFormatException("root element is not <event>");
            }
            Map<String, String> ev = attributes(r);
            Map<String, String> point = null;
            XmlElement detail = null;
            while (r.hasNext()) {
                int e = r.next();
                if (e == XMLStreamConstants.START_ELEMENT) {
                    String name = r.getLocalName();
                    if ("point".equals(name)) {
                        point = attributes(r);
                        skipElement(r);
                    } else if ("detail".equals(name)) {
                        detail = readElement(r);
                    } else {
                        skipElement(r);
                    }
                } else if (e == XMLStreamConstants.END_ELEMENT && "event".equals(r.getLocalName())) {
                    break;
                }
            }
            if (point == null) {
                throw new CotFormatException("event has no <point>");
            }
            return new CotEvent(
                require(ev, "uid"), require(ev, "type"), ev.get("how"),
                parseTime(require(ev, "time")), parseTime(require(ev, "start")), parseTime(require(ev, "stale")),
                number(point, "lat", Double.NaN), number(point, "lon", Double.NaN),
                number(point, "hae", CotEvent.UNKNOWN), number(point, "ce", CotEvent.UNKNOWN),
                number(point, "le", CotEvent.UNKNOWN),
                detail, ev.get("access"), ev.get("qos"), ev.get("opex"));
        } catch (XMLStreamException ex) {
            throw new CotFormatException("malformed CoT XML: " + ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            if (ex instanceof CotFormatException cfe) {
                throw cfe;
            }
            throw new CotFormatException(ex.getMessage(), ex);
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (XMLStreamException ignored) {
                    // nothing left to release for a string source
                }
            }
        }
    }

    /** Parses detail children given without the {@code <detail>} wrapper, as TAK Protocol v1 carries them. */
    public static XmlElement parseDetailChildren(String innerXml) {
        if (innerXml == null || innerXml.isBlank()) {
            return new XmlElement("detail", Map.of(), List.of(), "");
        }
        XMLStreamReader r = null;
        try {
            synchronized (FACTORY) {
                r = FACTORY.createXMLStreamReader(new StringReader("<detail>" + innerXml + "</detail>"));
            }
            while (r.hasNext() && r.next() != XMLStreamConstants.START_ELEMENT) {
                // skip to the wrapper
            }
            return readElement(r);
        } catch (XMLStreamException ex) {
            throw new CotFormatException("malformed detail XML: " + ex.getMessage(), ex);
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (XMLStreamException ignored) {
                    // nothing left to release for a string source
                }
            }
        }
    }

    public static String write(CotEvent e) {
        StringBuilder sb = new StringBuilder(512);
        sb.append(HEADER).append('\n');
        writeEvent(e, sb);
        return sb.toString();
    }

    /** The event element alone, as embedded in a protobuf-less stream or a data package. */
    public static void writeEvent(CotEvent e, StringBuilder sb) {
        sb.append("<event version=\"").append(CotEvent.VERSION).append('"');
        attr(sb, "uid", e.uid());
        attr(sb, "type", e.type());
        if (e.access() != null) {
            attr(sb, "access", e.access());
        }
        if (e.qos() != null) {
            attr(sb, "qos", e.qos());
        }
        if (e.opex() != null) {
            attr(sb, "opex", e.opex());
        }
        attr(sb, "how", e.how());
        attr(sb, "time", formatTime(e.time()));
        attr(sb, "start", formatTime(e.start()));
        attr(sb, "stale", formatTime(e.stale()));
        sb.append("><point");
        attr(sb, "lat", plain(e.lat()));
        attr(sb, "lon", plain(e.lon()));
        attr(sb, "hae", plain(e.hae()));
        attr(sb, "ce", plain(e.ce()));
        attr(sb, "le", plain(e.le()));
        sb.append("/>");
        e.detail().writeTo(sb);
        sb.append("</event>");
    }

    public static String formatTime(Instant t) {
        return TIME.format(t.truncatedTo(ChronoUnit.MILLIS));
    }

    public static Instant parseTime(String s) {
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ex) {
            // some senders write an explicit offset instead of Z
            return OffsetDateTime.parse(s).toInstant();
        }
    }

    static String plain(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            return plain(CotEvent.UNKNOWN);
        }
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return (long) v + ".0";
        }
        String s = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
        return s.indexOf('.') < 0 ? s + ".0" : s;
    }

    private static void attr(StringBuilder sb, String key, String value) {
        sb.append(' ').append(key).append("=\"");
        XmlElement.escape(value, true, sb);
        sb.append('"');
    }

    private static Map<String, String> attributes(XMLStreamReader r) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < r.getAttributeCount(); i++) {
            String prefix = r.getAttributePrefix(i);
            String key = prefix == null || prefix.isEmpty() ? r.getAttributeLocalName(i)
                : prefix + ":" + r.getAttributeLocalName(i);
            m.put(key, r.getAttributeValue(i));
        }
        return m;
    }

    // reads the element the reader is on, iteratively so a hostile document cannot overflow the stack
    private static XmlElement readElement(XMLStreamReader r) throws XMLStreamException {
        record Frame(String name, Map<String, String> attrs, List<XmlElement> kids, StringBuilder text) {
        }
        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(r.getLocalName(), attributes(r), new ArrayList<>(), new StringBuilder()));
        while (r.hasNext()) {
            int e = r.next();
            switch (e) {
                case XMLStreamConstants.START_ELEMENT ->
                    stack.push(new Frame(r.getLocalName(), attributes(r), new ArrayList<>(), new StringBuilder()));
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> {
                    if (!r.isWhiteSpace() || !stack.peek().text().isEmpty()) {
                        stack.peek().text().append(r.getText());
                    }
                }
                case XMLStreamConstants.END_ELEMENT -> {
                    Frame f = stack.pop();
                    XmlElement done = new XmlElement(f.name(), f.attrs(), f.kids(), f.text().toString().strip());
                    if (stack.isEmpty()) {
                        return done;
                    }
                    stack.peek().kids().add(done);
                }
                default -> {
                    // comments and processing instructions are dropped
                }
            }
        }
        throw new XMLStreamException("unterminated element");
    }

    private static void skipElement(XMLStreamReader r) throws XMLStreamException {
        int depth = 1;
        while (depth > 0 && r.hasNext()) {
            int e = r.next();
            if (e == XMLStreamConstants.START_ELEMENT) {
                depth++;
            } else if (e == XMLStreamConstants.END_ELEMENT) {
                depth--;
            }
        }
    }

    private static String require(Map<String, String> m, String key) {
        String v = m.get(key);
        if (v == null || v.isBlank()) {
            throw new CotFormatException("event is missing " + key);
        }
        return v;
    }

    private static double number(Map<String, String> m, String key, double fallback) {
        String v = m.get(key);
        if (v == null || v.isBlank()) {
            if (Double.isNaN(fallback)) {
                throw new CotFormatException("point is missing " + key);
            }
            return fallback;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException ex) {
            throw new CotFormatException("point " + key + " is not a number: " + v, ex);
        }
    }
}
