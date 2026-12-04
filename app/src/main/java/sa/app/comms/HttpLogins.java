package sa.app.comms;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import sa.app.Settings;

/** Saved user names for web servers, with their passwords in the system keychain. */
public final class HttpLogins {

    /** A host and the user name that signs in to it. */
    public record Login(String host, String user) {
    }

    private static final String LIST = "http.logins";

    private HttpLogins() {
    }

    public static List<Login> list(Settings s) {
        List<Login> out = new ArrayList<>();
        for (String line : s.get(LIST, "").split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0) {
                out.add(new Login(line.substring(0, tab), line.substring(tab + 1)));
            }
        }
        return out;
    }

    /** Saves a login for a host, replacing any earlier one for it. */
    public static void add(Settings s, String host, String user, char[] password) {
        String h = normalize(host);
        if (h.isEmpty() || user == null || user.isBlank() || user.contains("\t") || user.contains("\n")) {
            throw new IllegalArgumentException("Enter a host and a user name");
        }
        List<Login> all = new ArrayList<>(list(s));
        all.removeIf(l -> l.host().equals(h));
        all.add(new Login(h, user.strip()));
        s.setKey(keyFor(h), new String(password));
        save(s, all);
    }

    public static void remove(Settings s, String host) {
        List<Login> all = new ArrayList<>(list(s));
        all.removeIf(l -> l.host().equals(host));
        s.setKey(keyFor(host), "");
        save(s, all);
    }

    /** A Basic Authorization header for the server a URL points at, when a login is saved for it. */
    public static Optional<String> header(Settings s, String url) {
        String host;
        try {
            host = normalize(URI.create(url.replace("{", "%7B").replace("}", "%7D")).getHost());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        for (Login l : list(s)) {
            if (l.host().equals(host)) {
                String pw = s.key(keyFor(host));
                String token = Base64.getEncoder().encodeToString((l.user() + ":" + pw).getBytes(StandardCharsets.UTF_8));
                return Optional.of("Basic " + token);
            }
        }
        return Optional.empty();
    }

    private static void save(Settings s, List<Login> all) {
        StringBuilder sb = new StringBuilder();
        all.forEach(l -> sb.append(l.host()).append('\t').append(l.user()).append('\n'));
        s.set(LIST, sb.toString().strip());
    }

    private static String keyFor(String host) {
        return "keys.http." + host;
    }

    // Host names compare without case, scheme, port or path.
    private static String normalize(String host) {
        if (host == null) {
            return "";
        }
        String h = host.strip().toLowerCase(Locale.ROOT);
        int scheme = h.indexOf("://");
        if (scheme >= 0) {
            h = h.substring(scheme + 3);
        }
        int cut = h.indexOf('/');
        h = cut >= 0 ? h.substring(0, cut) : h;
        cut = h.lastIndexOf(':');
        return cut > 0 && h.indexOf(']') < cut ? h.substring(0, cut) : h;
    }
}
