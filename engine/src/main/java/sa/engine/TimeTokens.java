package sa.engine;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Fills date tokens in live layer URLs. */
public final class TimeTokens {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
        .withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'",
        Locale.ROOT).withZone(ZoneOffset.UTC);

    private TimeTokens() {
    }

    public static String resolve(String url, int refreshSeconds, Instant now) {
        if (url == null || (!url.contains("{date}") && !url.contains("{datetime}"))) {
            return url;
        }
        long step = Math.max(60, refreshSeconds);
        long t = now.getEpochSecond() - 2 * step;
        Instant at = Instant.ofEpochSecond(t - Math.floorMod(t, step));
        // Daily products use yesterday's date.
        Instant day = refreshSeconds >= 86_400 ? now.minusSeconds(86_400) : at;
        return url.replace("{datetime}", DATETIME.format(at)).replace("{date}", DATE.format(day));
    }

    public static ImagerySource resolve(ImagerySource s, Instant now) {
        return switch (s) {
            case ImagerySource.UrlTemplate u -> new ImagerySource.UrlTemplate(u.name(),
                resolve(u.url(), u.refreshSeconds(), now), u.headers(), u.minLevel(), u.maxLevel(), u.tileSize(),
                u.geographic(), u.credit(), u.refreshSeconds());
            case ImagerySource.Wmts w -> new ImagerySource.Wmts(w.name(), resolve(w.url(), w.refreshSeconds(), now),
                w.layer(), w.style(), w.tileMatrixSet(), w.format(), w.geographic(), w.headers(), w.maxLevel(),
                w.credit(), w.refreshSeconds());
            default -> s;
        };
    }
}
