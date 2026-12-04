package sa.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Reads the server connections from a TAK Server, OpenTAKServer or FreeTAKServer connection package. */
public final class ConnectionPackage {

    /** Connection packages are a few kilobytes, so anything far larger is not one. */
    public static final int MAX_BYTES = 16 << 20;
    private static final int MAX_SERVERS = 32;
    private static final XMLInputFactory XML = XMLInputFactory.newFactory();

    static {
        XML.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XML.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        XML.setProperty(XMLInputFactory.IS_COALESCING, true);
    }

    /** One server connection, with the trust store and client certificate files the package names. */
    public record Server(String description, String host, int port, String protocol, String trustStoreName,
                         byte[] trustStore, char[] trustStorePassword, String clientCertName, byte[] clientCert,
                         char[] clientCertPassword, boolean enroll, boolean useAuth) {
    }

    /** Host, port and protocol from an ATAK connect string such as "tak.example.org:8089:ssl". */
    public record ConnectString(String host, int port, String protocol) {
    }

    private ConnectionPackage() {
    }

    /** Splits a connect string, or returns null when it is not one. */
    public static ConnectString connectString(String text) {
        if (text == null) {
            return null;
        }
        String s = text.strip();
        int protoColon = s.lastIndexOf(':');
        if (protoColon <= 0) {
            return null;
        }
        int portColon = s.lastIndexOf(':', protoColon - 1);
        if (portColon <= 0) {
            return null;
        }
        int port;
        try {
            port = Integer.parseInt(s.substring(portColon + 1, protoColon));
        } catch (NumberFormatException e) {
            return null;
        }
        String host = s.substring(0, portColon);
        if (host.length() > 2 && host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        String protocol = s.substring(protoColon + 1).toLowerCase(Locale.ROOT);
        if (port < 1 || port > 65535 || host.isBlank() || protocol.isBlank()) {
            return null;
        }
        return new ConnectString(host, port, protocol);
    }

    /** The servers in a package, or an empty list when it has none. */
    public static List<Server> read(byte[] zip) throws IOException {
        List<Server> servers = new ArrayList<>();
        if (zip.length > MAX_BYTES) {
            return servers;
        }
        Map<String, byte[]> files = new LinkedHashMap<>();
        // WinTAK packages wrap the real package in a zip inside the zip.
        for (Map.Entry<String, byte[]> e : entries(zip).entrySet()) {
            if (e.getKey().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                files.putAll(entries(e.getValue()));
            } else {
                files.put(e.getKey(), e.getValue());
            }
        }
        Map<String, byte[]> certificates = new HashMap<>();
        Map<String, String> certificateNames = new HashMap<>();
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            String lower = e.getKey().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".p12") || lower.endsWith(".pfx")) {
                certificates.putIfAbsent(baseName(lower), e.getValue());
                certificateNames.putIfAbsent(baseName(lower), baseName(e.getKey()));
            }
        }
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            if (!e.getKey().toLowerCase(Locale.ROOT).endsWith(".pref")) {
                continue;
            }
            Map<String, Map<String, String>> groups = preferences(new String(e.getValue(), StandardCharsets.UTF_8));
            Map<String, String> streams = groups.get("cot_streams");
            if (streams == null) {
                continue;
            }
            Map<String, String> defaults = groups.getOrDefault("com.atakmap.app_preferences", Map.of());
            int count;
            try {
                count = Math.clamp(Integer.parseInt(streams.getOrDefault("count", "0").strip()), 0, MAX_SERVERS);
            } catch (NumberFormatException ex) {
                count = 0;
            }
            for (int i = 0; i < count && servers.size() < MAX_SERVERS; i++) {
                ConnectString c = connectString(streams.get("connectString" + i));
                if (c == null || servers.stream().anyMatch(s -> s.host().equals(c.host()) && s.port() == c.port()
                    && s.protocol().equals(c.protocol()))) {
                    continue;
                }
                String ca = baseName(value(streams, "caLocation" + i, value(defaults, "caLocation", "")))
                    .toLowerCase(Locale.ROOT);
                String client = baseName(value(streams, "certificateLocation" + i,
                    value(defaults, "certificateLocation", ""))).toLowerCase(Locale.ROOT);
                servers.add(new Server(value(streams, "description" + i, c.host()), c.host(), c.port(), c.protocol(),
                    certificateNames.get(ca), certificates.get(ca),
                    value(streams, "caPassword" + i, value(defaults, "caPassword", "")).toCharArray(),
                    certificateNames.get(client), certificates.get(client),
                    value(streams, "clientPassword" + i, value(defaults, "clientPassword", "")).toCharArray(),
                    "true".equals(streams.get("enrollForCertificateWithTrust" + i))
                        || "true".equals(streams.get("enrollForCertificate" + i)),
                    "true".equals(streams.get("useAuth" + i))));
            }
        }
        return servers;
    }

    private static String value(Map<String, String> m, String key, String fallback) {
        String v = m.get(key);
        return v == null || v.isBlank() ? fallback : v.strip();
    }

    private static String baseName(String path) {
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash < 0 ? path : path.substring(slash + 1);
    }

    // Reads every file in a zip, stopping at the size limit.
    private static Map<String, byte[]> entries(byte[] zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_BYTES) {
                        throw new IOException("the package is larger than a connection package can be");
                    }
                    data.write(buf, 0, n);
                }
                out.put(e.getName(), data.toByteArray());
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("the package is not a readable zip", e);
        }
        return out;
    }

    // Reads the entries of each named preference group in a preference file.
    private static Map<String, Map<String, String>> preferences(String xml) throws IOException {
        Map<String, Map<String, String>> groups = new HashMap<>();
        try (InputStream in = new ByteArrayInputStream(xml.strip().getBytes(StandardCharsets.UTF_8))) {
            XMLStreamReader r = XML.createXMLStreamReader(in);
            Map<String, String> group = null;
            while (r.hasNext()) {
                int event = r.next();
                if (event == XMLStreamConstants.DTD) {
                    throw new IOException("the package's settings declare a document type");
                }
                if (event != XMLStreamConstants.START_ELEMENT) {
                    continue;
                }
                if (r.getLocalName().equals("preference")) {
                    String name = r.getAttributeValue(null, "name");
                    group = groups.computeIfAbsent(name == null ? "" : name, k -> new HashMap<>());
                } else if (r.getLocalName().equals("entry") && group != null) {
                    String key = r.getAttributeValue(null, "key");
                    String text = r.getElementText();
                    if (key != null) {
                        group.put(key, text.strip());
                    }
                }
            }
        } catch (XMLStreamException e) {
            return Map.of();
        }
        return groups;
    }
}
