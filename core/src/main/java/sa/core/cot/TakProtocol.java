package sa.core.cot;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * TAK Protocol: version 0 is plain CoT XML; version 1 is a protobuf {@code TakMessage}.
 * Mesh packets carry {@code 0xbf <version> 0xbf} in front of the payload; streams carry {@code 0xbf <length>}.
 * The protobuf is encoded by hand, field numbers per the published takproto definitions.
 */
public final class TakProtocol {

    public static final int MAGIC = 0xbf;

    // detail elements v1 carries as typed fields, with the attributes each may hold
    private static final Map<String, Set<String>> TYPED = Map.of(
        "contact", Set.of("endpoint", "callsign"),
        "__group", Set.of("name", "role"),
        "precisionlocation", Set.of("geopointsrc", "altsrc"),
        "status", Set.of("battery"),
        "takv", Set.of("device", "platform", "os", "version"),
        "track", Set.of("speed", "course"));

    private TakProtocol() {
    }

    /** Decodes a mesh datagram in either version. */
    public static CotEvent decodeMesh(byte[] packet, int length) {
        if (length >= 3 && (packet[0] & 0xff) == MAGIC) {
            int[] pos = {1};
            long version = readVarint(packet, pos, length);
            if (pos[0] >= length || (packet[pos[0]] & 0xff) != MAGIC) {
                throw new CotFormatException("bad TAK protocol header");
            }
            pos[0]++;
            if (version != 1) {
                throw new CotFormatException("unsupported TAK protocol version " + version);
            }
            return decodePayload(packet, pos[0], length);
        }
        return CotXml.parse(new String(packet, 0, length, StandardCharsets.UTF_8));
    }

    public static byte[] encodeMesh(CotEvent e, int version) {
        if (version == 0) {
            return CotXml.write(e).getBytes(StandardCharsets.UTF_8);
        }
        if (version != 1) {
            throw new IllegalArgumentException("unsupported TAK protocol version " + version);
        }
        byte[] payload = encodePayload(e);
        ByteArrayOutputStream out = new ByteArrayOutputStream(payload.length + 3);
        out.write(MAGIC);
        writeVarint(out, 1);
        out.write(MAGIC);
        out.writeBytes(payload);
        return out.toByteArray();
    }

    /** One streaming frame: magic, payload length, payload. */
    public static byte[] encodeStreamFrame(CotEvent e) {
        byte[] payload = encodePayload(e);
        ByteArrayOutputStream out = new ByteArrayOutputStream(payload.length + 6);
        out.write(MAGIC);
        writeVarint(out, payload.length);
        out.writeBytes(payload);
        return out.toByteArray();
    }

    public static byte[] encodePayload(CotEvent e) {
        ByteArrayOutputStream ev = new ByteArrayOutputStream(256);
        string(ev, 1, e.type());
        string(ev, 2, e.access());
        string(ev, 3, e.qos());
        string(ev, 4, e.opex());
        string(ev, 5, e.uid());
        uint64(ev, 6, e.time().toEpochMilli());
        uint64(ev, 7, e.start().toEpochMilli());
        uint64(ev, 8, e.stale().toEpochMilli());
        string(ev, 9, e.how());
        fixed64(ev, 10, e.lat());
        fixed64(ev, 11, e.lon());
        fixed64(ev, 12, e.hae());
        fixed64(ev, 13, e.ce());
        fixed64(ev, 14, e.le());
        message(ev, 15, encodeDetail(e.detail()));

        ByteArrayOutputStream msg = new ByteArrayOutputStream(ev.size() + 4);
        message(msg, 2, ev.toByteArray());
        return msg.toByteArray();
    }

    public static CotEvent decodePayload(byte[] b, int from, int to) {
        int[] pos = {from};
        byte[] event = null;
        while (pos[0] < to) {
            long tag = readVarint(b, pos, to);
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 2 && wire == 2) {
                event = readBytes(b, pos, to);
            } else {
                skip(b, pos, to, wire);
            }
        }
        if (event == null) {
            throw new CotFormatException("TAK message has no CoT event");
        }
        return decodeEvent(event);
    }

    private static CotEvent decodeEvent(byte[] b) {
        String type = null;
        String access = null;
        String qos = null;
        String opex = null;
        String uid = null;
        String how = null;
        long send = 0;
        long start = 0;
        long stale = 0;
        double lat = 0;
        double lon = 0;
        double hae = 0;
        double ce = 0;
        double le = 0;
        XmlElement detail = null;
        int[] pos = {0};
        while (pos[0] < b.length) {
            long tag = readVarint(b, pos, b.length);
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            switch (field) {
                case 1 -> type = readString(b, pos, wire);
                case 2 -> access = readString(b, pos, wire);
                case 3 -> qos = readString(b, pos, wire);
                case 4 -> opex = readString(b, pos, wire);
                case 5 -> uid = readString(b, pos, wire);
                case 6 -> send = readUint(b, pos, wire);
                case 7 -> start = readUint(b, pos, wire);
                case 8 -> stale = readUint(b, pos, wire);
                case 9 -> how = readString(b, pos, wire);
                case 10 -> lat = readDouble(b, pos, wire);
                case 11 -> lon = readDouble(b, pos, wire);
                case 12 -> hae = readDouble(b, pos, wire);
                case 13 -> ce = readDouble(b, pos, wire);
                case 14 -> le = readDouble(b, pos, wire);
                case 15 -> {
                    expectWire(wire, 2);
                    detail = decodeDetail(readBytes(b, pos, b.length));
                }
                default -> skip(b, pos, b.length, wire);
            }
        }
        return new CotEvent(uid, type, how, Instant.ofEpochMilli(send), Instant.ofEpochMilli(start),
            Instant.ofEpochMilli(stale), lat, lon, hae, ce, le, detail, blankToNull(access), blankToNull(qos),
            blankToNull(opex));
    }

    private static byte[] encodeDetail(XmlElement detail) {
        ByteArrayOutputStream d = new ByteArrayOutputStream(128);
        StringBuilder xml = new StringBuilder();
        Map<String, XmlElement> typed = new LinkedHashMap<>();
        for (XmlElement child : detail.children()) {
            Set<String> allowed = TYPED.get(child.name());
            boolean fits = allowed != null && !typed.containsKey(child.name()) && child.children().isEmpty()
                && child.text().isEmpty() && allowed.containsAll(child.attributes().keySet())
                && numericOk(child);
            if (fits) {
                typed.put(child.name(), child);
            } else {
                child.writeTo(xml);
            }
        }
        string(d, 1, xml.toString());
        XmlElement c = typed.get("contact");
        if (c != null) {
            ByteArrayOutputStream m = new ByteArrayOutputStream();
            string(m, 1, c.attr("endpoint"));
            string(m, 2, c.attr("callsign"));
            message(d, 2, m.toByteArray());
        }
        XmlElement g = typed.get("__group");
        if (g != null) {
            ByteArrayOutputStream m = new ByteArrayOutputStream();
            string(m, 1, g.attr("name"));
            string(m, 2, g.attr("role"));
            message(d, 3, m.toByteArray());
        }
        XmlElement p = typed.get("precisionlocation");
        if (p != null) {
            ByteArrayOutputStream m = new ByteArrayOutputStream();
            string(m, 1, p.attr("geopointsrc"));
            string(m, 2, p.attr("altsrc"));
            message(d, 4, m.toByteArray());
        }
        XmlElement s = typed.get("status");
        if (s != null) {
            ByteArrayOutputStream m = new ByteArrayOutputStream();
            if (s.attr("battery") != null) {
                uint64(m, 1, Long.parseLong(s.attr("battery").trim()));
            }
            message(d, 5, m.toByteArray());
        }
        XmlElement v = typed.get("takv");
        if (v != null) {
            ByteArrayOutputStream m = new ByteArrayOutputStream();
            string(m, 1, v.attr("device"));
            string(m, 2, v.attr("platform"));
            string(m, 3, v.attr("os"));
            string(m, 4, v.attr("version"));
            message(d, 6, m.toByteArray());
        }
        XmlElement t = typed.get("track");
        if (t != null) {
            ByteArrayOutputStream m = new ByteArrayOutputStream();
            fixed64(m, 1, Double.parseDouble(t.attr("speed")));
            fixed64(m, 2, Double.parseDouble(t.attr("course")));
            message(d, 7, m.toByteArray());
        }
        return d.toByteArray();
    }

    // only move an element into a typed field when the field can hold its values exactly
    private static boolean numericOk(XmlElement e) {
        try {
            if (e.name().equals("status")) {
                String bat = e.attr("battery");
                if (bat == null) {
                    return false;
                }
                long v = Long.parseLong(bat.trim());
                return v >= 0 && v <= 0xffffffffL && bat.equals(Long.toString(v));
            }
            if (e.name().equals("track")) {
                String sp = e.attr("speed");
                String co = e.attr("course");
                if (sp == null || co == null) {
                    return false;
                }
                return CotXml.plain(Double.parseDouble(sp)).equals(sp)
                    && CotXml.plain(Double.parseDouble(co)).equals(co);
            }
            // an empty string and a missing field look the same in protobuf
            return e.attributes().values().stream().noneMatch(String::isEmpty);
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static XmlElement decodeDetail(byte[] b) {
        String xml = "";
        List<XmlElement> typed = new ArrayList<>();
        int[] pos = {0};
        while (pos[0] < b.length) {
            long tag = readVarint(b, pos, b.length);
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field >= 2 && field <= 7 && wire == 2) {
                typed.add(decodeTyped(field, readBytes(b, pos, b.length)));
            } else if (field == 1) {
                xml = readString(b, pos, wire);
            } else {
                // extension-encoded details are not advertised by us, so they are skipped
                skip(b, pos, b.length, wire);
            }
        }
        XmlElement parsed = CotXml.parseDetailChildren(xml);
        List<XmlElement> children = new ArrayList<>(typed);
        children.addAll(parsed.children());
        return new XmlElement("detail", Map.of(), children, "");
    }

    private static XmlElement decodeTyped(int field, byte[] b) {
        Map<String, String> attrs = new LinkedHashMap<>();
        int[] pos = {0};
        String name = switch (field) {
            case 2 -> "contact";
            case 3 -> "__group";
            case 4 -> "precisionlocation";
            case 5 -> "status";
            case 6 -> "takv";
            default -> "track";
        };
        String[] keys = switch (field) {
            case 2 -> new String[] {"endpoint", "callsign"};
            case 3 -> new String[] {"name", "role"};
            case 4 -> new String[] {"geopointsrc", "altsrc"};
            case 5 -> new String[] {"battery"};
            case 6 -> new String[] {"device", "platform", "os", "version"};
            default -> new String[] {"speed", "course"};
        };
        if (field == 5) {
            attrs.put("battery", "0");
        }
        if (field == 7) {
            attrs.put("speed", "0.0");
            attrs.put("course", "0.0");
        }
        while (pos[0] < b.length) {
            long tag = readVarint(b, pos, b.length);
            int f = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (f < 1 || f > keys.length) {
                skip(b, pos, b.length, wire);
                continue;
            }
            String key = keys[f - 1];
            if (field == 5) {
                attrs.put(key, Long.toString(readUint(b, pos, wire)));
            } else if (field == 7) {
                attrs.put(key, CotXml.plain(readDouble(b, pos, wire)));
            } else {
                String v = readString(b, pos, wire);
                if (!v.isEmpty()) {
                    attrs.put(key, v);
                }
            }
        }
        // keep the attribute order fixed whatever order the fields arrived in
        Map<String, String> ordered = new LinkedHashMap<>();
        for (String k : keys) {
            if (attrs.containsKey(k)) {
                ordered.put(k, attrs.get(k));
            }
        }
        return XmlElement.of(name, ordered);
    }

    // protobuf primitives

    static void writeVarint(ByteArrayOutputStream out, long v) {
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        out.write((int) v);
    }

    static long readVarint(byte[] b, int[] pos, int limit) {
        long result = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (pos[0] >= limit) {
                throw new CotFormatException("truncated varint");
            }
            int x = b[pos[0]++] & 0xff;
            result |= (long) (x & 0x7F) << shift;
            if ((x & 0x80) == 0) {
                return result;
            }
        }
        throw new CotFormatException("varint too long");
    }

    private static void tag(ByteArrayOutputStream out, int field, int wire) {
        writeVarint(out, ((long) field << 3) | wire);
    }

    private static void string(ByteArrayOutputStream out, int field, String s) {
        if (s == null || s.isEmpty()) {
            return;
        }
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        tag(out, field, 2);
        writeVarint(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static void message(ByteArrayOutputStream out, int field, byte[] body) {
        tag(out, field, 2);
        writeVarint(out, body.length);
        out.writeBytes(body);
    }

    private static void uint64(ByteArrayOutputStream out, int field, long v) {
        if (v == 0) {
            return;
        }
        tag(out, field, 0);
        writeVarint(out, v);
    }

    private static void fixed64(ByteArrayOutputStream out, int field, double d) {
        if (d == 0.0 && Double.doubleToRawLongBits(d) == 0) {
            return;
        }
        tag(out, field, 1);
        long bits = Double.doubleToRawLongBits(d);
        for (int i = 0; i < 8; i++) {
            out.write((int) (bits >>> (8 * i)) & 0xff);
        }
    }

    private static byte[] readBytes(byte[] b, int[] pos, int limit) {
        long len = readVarint(b, pos, limit);
        if (len < 0 || pos[0] + len > limit) {
            throw new CotFormatException("length runs past the end of the message");
        }
        byte[] out = new byte[(int) len];
        System.arraycopy(b, pos[0], out, 0, (int) len);
        pos[0] += (int) len;
        return out;
    }

    private static String readString(byte[] b, int[] pos, int wire) {
        expectWire(wire, 2);
        return new String(readBytes(b, pos, b.length), StandardCharsets.UTF_8);
    }

    private static long readUint(byte[] b, int[] pos, int wire) {
        expectWire(wire, 0);
        return readVarint(b, pos, b.length);
    }

    private static double readDouble(byte[] b, int[] pos, int wire) {
        expectWire(wire, 1);
        if (pos[0] + 8 > b.length) {
            throw new CotFormatException("truncated double");
        }
        long bits = 0;
        for (int i = 0; i < 8; i++) {
            bits |= (long) (b[pos[0] + i] & 0xff) << (8 * i);
        }
        pos[0] += 8;
        return Double.longBitsToDouble(bits);
    }

    private static void skip(byte[] b, int[] pos, int limit, int wire) {
        switch (wire) {
            case 0 -> readVarint(b, pos, limit);
            case 1 -> pos[0] += 8;
            case 2 -> {
                long len = readVarint(b, pos, limit);
                pos[0] += (int) len;
            }
            case 5 -> pos[0] += 4;
            default -> throw new CotFormatException("unsupported protobuf wire type " + wire);
        }
        if (pos[0] > limit) {
            throw new CotFormatException("field runs past the end of the message");
        }
    }

    private static void expectWire(int actual, int expected) {
        if (actual != expected) {
            throw new CotFormatException("wire type " + actual + ", expected " + expected);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
