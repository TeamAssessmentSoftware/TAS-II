package sa.app;

import java.nio.file.Path;
import java.util.Locale;

/** Names and folders. The only place the product name appears in code. */
public final class Product {

    public static final String NAME = "TAS II";
    public static final String ORGANIZATION = "Team Assessment Software";
    public static final String VERSION = versionFromManifest();

    private Product() {
    }

    public static String userAgent() {
        return "TAS-II/" + VERSION;
    }

    /** Settings and data folder for this user, per platform convention. */
    public static Path dataDir() {
        String override = System.getProperty("sa.data");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            return Path.of(appData != null ? appData : home, ORGANIZATION, NAME);
        }
        if (os.contains("mac")) {
            return Path.of(home, "Library", "Application Support", NAME);
        }
        String xdg = System.getenv("XDG_CONFIG_HOME");
        return Path.of(xdg != null && !xdg.isBlank() ? xdg : home + "/.config", "tas2");
    }

    public static Path cacheDir() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.contains("win") || os.contains("mac") || System.getProperty("sa.data") != null) {
            return dataDir().resolve("cache");
        }
        String xdg = System.getenv("XDG_CACHE_HOME");
        return Path.of(xdg != null && !xdg.isBlank() ? xdg : System.getProperty("user.home") + "/.cache", "tas2");
    }

    private static String versionFromManifest() {
        String v = Product.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }
}
