package sa.app.model;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Saved video and sensor stream addresses, stored one per line as name and address. */
public final class SensorFeeds {

    /** Address schemes a feed may use. */
    public static final Set<String> SCHEMES = Set.of("rtsp", "rtsps", "rtmp", "rtmps", "http", "https", "udp", "rtp",
        "srt", "tcp");

    /** One named stream. */
    public record Feed(String name, String url) {
        public Feed {
            name = name == null ? "" : name.replaceAll("[\\t\\r\\n]", " ").strip();
            url = url == null ? "" : url.strip();
        }
    }

    private SensorFeeds() {
    }

    /** Checks a feed's address and returns a reason it cannot be used, or null when it can. */
    public static String problem(Feed f) {
        if (f.name().isEmpty()) {
            return "Enter a name";
        }
        try {
            URI u = new URI(f.url());
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (!SCHEMES.contains(scheme)) {
                return "The address must start with rtsp, rtmp, http, https, udp, rtp, srt or tcp";
            }
            if (u.getHost() == null && !scheme.equals("udp") && !scheme.equals("rtp")) {
                return "The address needs a host";
            }
        } catch (java.net.URISyntaxException e) {
            return "Cannot read that address";
        }
        return null;
    }

    public static List<Feed> parse(String text) {
        List<Feed> out = new ArrayList<>();
        for (String line : text == null ? new String[0] : text.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0) {
                Feed f = new Feed(line.substring(0, tab), line.substring(tab + 1));
                if (problem(f) == null) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    public static String format(List<Feed> feeds) {
        StringBuilder sb = new StringBuilder();
        feeds.forEach(f -> sb.append(f.name()).append('\t').append(f.url()).append('\n'));
        return sb.toString().strip();
    }
}
