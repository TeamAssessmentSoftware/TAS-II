package sa.app.comms;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import sa.core.cot.CotEvent;
import sa.core.cot.CotXml;
import sa.net.TakServerConnection;

/** TAK Server Data Sync feeds over the Marti mission API. */
public final class MissionApi {

    /** One feed as the server lists it. */
    public record Feed(String name, String description, String creatorUid, String createTime, int items, int files) {
    }

    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final TakServerConnection.Config server;
    private final int port;
    private final String clientUid;
    private final String authorization;

    public MissionApi(TakServerConnection.Config server, int port, String clientUid, String authorization) {
        this.server = server;
        this.port = port;
        this.clientUid = clientUid;
        this.authorization = authorization;
    }

    /** The API port a TAK Server usually serves, 8443 over TLS and 8080 without. */
    public static int defaultPort(TakServerConnection.Config server) {
        return server.tls() ? 8443 : 8080;
    }

    public List<Feed> list() throws IOException {
        JsonObject env = JsonParser.parseString(text(call("GET", "/Marti/api/missions", ""))).getAsJsonObject();
        List<Feed> out = new ArrayList<>();
        JsonArray data = env.has("data") && env.get("data").isJsonArray() ? env.getAsJsonArray("data") : new JsonArray();
        for (JsonElement e : data) {
            JsonObject m = e.getAsJsonObject();
            out.add(new Feed(str(m, "name"), str(m, "description"), str(m, "creatorUid"), str(m, "createTime"),
                size(m, "uids"), size(m, "contents")));
        }
        return out;
    }

    public void create(String name, String description) throws IOException {
        text(call("PUT", "/Marti/api/missions/" + path(name), "creatorUid=" + query(clientUid) + "&description="
            + query(description) + "&tool=public"));
    }

    public void subscribe(String name) throws IOException {
        text(call("PUT", "/Marti/api/missions/" + path(name) + "/subscription", "uid=" + query(clientUid)));
    }

    public void unsubscribe(String name) throws IOException {
        text(call("DELETE", "/Marti/api/missions/" + path(name) + "/subscription", "uid=" + query(clientUid)));
    }

    /** The map items in a feed as CoT events. */
    public List<CotEvent> items(String name) throws IOException {
        String xml = text(call("GET", "/Marti/api/missions/" + path(name) + "/cot", ""));
        List<CotEvent> out = new ArrayList<>();
        int from = 0;
        while (true) {
            int start = xml.indexOf("<event", from);
            if (start < 0) {
                break;
            }
            int end = xml.indexOf("</event>", start);
            if (end < 0) {
                break;
            }
            try {
                out.add(CotXml.parse(xml.substring(start, end + "</event>".length())));
            } catch (RuntimeException e) {
                // Skips an event the parser cannot read and keeps the rest.
            }
            from = end + 1;
        }
        return out;
    }

    private HttpURLConnection call(String method, String path, String query) throws IOException {
        URI uri = URI.create((server.tls() ? "https" : "http") + "://" + server.host() + ":" + port + path
            + (query.isEmpty() ? "" : "?" + query));
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        if (c instanceof HttpsURLConnection https) {
            try {
                https.setSSLSocketFactory(TakServerConnection.sslContext(server).getSocketFactory());
            } catch (GeneralSecurityException e) {
                throw new IOException("Cannot set up TLS for " + server.host() + ": " + e.getMessage(), e);
            }
            if (!server.checkName() && server.trustStore() != null) {
                https.setHostnameVerifier((host, session) -> true);
            }
        }
        c.setRequestMethod(method);
        if (authorization != null) {
            c.setRequestProperty("Authorization", authorization);
        }
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        return c;
    }

    private static String text(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
            byte[] body = in == null ? new byte[0] : in.readNBytes(MAX_BYTES);
            String s = new String(body, StandardCharsets.UTF_8);
            if (code >= 400) {
                throw new IOException("The server answered " + code + (s.isBlank() ? "" : ": " + s.strip()));
            }
            return s;
        } finally {
            c.disconnect();
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    private static int size(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key).size() : 0;
    }

    private static String path(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String query(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
