package sa.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Locale;
import org.slf4j.LoggerFactory;

/** Product name and per-user folders. */
public final class Product {

    public static final String NAME = "TAS II";
    public static final String ORGANIZATION = "Team Assessment Software";
    public static final String VERSION = versionFromManifest();

    private Product() {
    }

    public static String userAgent() {
        return "TAS-II/" + VERSION;
    }

    /** True when -Dsa.data sets a custom data folder. */
    public static boolean customDataDir() {
        String override = System.getProperty("sa.data");
        return override != null && !override.isBlank();
    }

    /** Restricts folders to the current user. */
    public static void makePrivate(Path... dirs) {
        for (Path dir : dirs) {
            try {
                Files.createDirectories(dir);
                Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
            } catch (UnsupportedOperationException e) {
                // Windows profiles are already private.
            } catch (IOException e) {
                LoggerFactory.getLogger(Product.class).warn("could not make {} private: {}", dir, e.getMessage());
            }
        }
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

    /** Map tile and elevation cache folder for this user, per platform convention. */
    public static Path cacheDir() {
        if (customDataDir()) {
            return dataDir().resolve("cache");
        }
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        if (os.contains("win")) {
            String local = System.getenv("LOCALAPPDATA");
            return Path.of(local != null && !local.isBlank() ? local : home, ORGANIZATION, NAME, "cache");
        }
        if (os.contains("mac")) {
            return Path.of(home, "Library", "Caches", NAME);
        }
        String xdg = System.getenv("XDG_CACHE_HOME");
        return Path.of(xdg != null && !xdg.isBlank() ? xdg : home + "/.cache", "tas2");
    }

    private static String versionFromManifest() {
        String v = Product.class.getPackage().getImplementationVersion();
        return v == null ? "dev" : v;
    }
}
