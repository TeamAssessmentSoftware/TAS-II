package sa.app.maps;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/** Reads the layer names a WMS or WMTS server offers from its capabilities document. */
public final class Capabilities {

    /** Layer names and, for WMTS, tile matrix set names. */
    public record Offer(List<String> layers, List<String> matrixSets) {
    }

    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private Capabilities() {
    }

    /** Asks a server for its capabilities, sending any headers such as a saved login. */
    public static Offer fetch(String baseUrl, boolean wmts, Map<String, String> headers) throws IOException {
        String sep = baseUrl.contains("?") ? (baseUrl.endsWith("?") || baseUrl.endsWith("&") ? "" : "&") : "?";
        URI uri = URI.create(baseUrl + sep + "SERVICE=" + (wmts ? "WMTS" : "WMS") + "&REQUEST=GetCapabilities");
        HttpRequest.Builder req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).GET();
        headers.forEach(req::header);
        try {
            HttpResponse<byte[]> r = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10)).build().send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() >= 400) {
                throw new IOException("The server answered " + r.statusCode());
            }
            if (r.body().length > MAX_BYTES) {
                throw new IOException("The capabilities document is too large");
            }
            return parse(r.body(), wmts);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    /** Reads layer names from a capabilities document without loading anything it points to. */
    public static Offer parse(byte[] xml, boolean wmts) throws IOException {
        Document doc;
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setExpandEntityReferences(false);
            f.setXIncludeAware(false);
            DocumentBuilder b = f.newDocumentBuilder();
            doc = b.parse(new ByteArrayInputStream(xml));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Cannot read the capabilities: " + e.getMessage(), e);
        }
        Set<String> layers = new LinkedHashSet<>();
        Set<String> sets = new LinkedHashSet<>();
        NodeList all = doc.getElementsByTagNameNS("*", "Layer");
        for (int i = 0; i < all.getLength(); i++) {
            Element layer = (Element) all.item(i);
            String name = childText(layer, wmts ? "Identifier" : "Name");
            if (name != null && !name.isBlank()) {
                layers.add(name.strip());
            }
        }
        if (wmts) {
            NodeList links = doc.getElementsByTagNameNS("*", "TileMatrixSet");
            for (int i = 0; i < links.getLength(); i++) {
                Element e = (Element) links.item(i);
                String id = childText(e, "Identifier");
                String text = id != null ? id : hasElements(e) ? null : e.getTextContent();
                if (text != null && !text.isBlank()) {
                    sets.add(text.strip());
                }
            }
        }
        return new Offer(new ArrayList<>(layers), new ArrayList<>(sets));
    }

    private static boolean hasElements(Element e) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element) {
                return true;
            }
        }
        return false;
    }

    // Text of the first direct child with a local name.
    private static String childText(Element e, String local) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && local.equals(c.getLocalName())) {
                return c.getTextContent();
            }
        }
        return null;
    }
}
