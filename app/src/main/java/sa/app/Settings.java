package sa.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * User settings in one properties file, written atomically. API keys live here too, so the file is
 * made readable by its owner only where the file system allows it.
 */
public final class Settings {

    private static final Logger LOG = LoggerFactory.getLogger(Settings.class);

    public static final String CALLSIGN = "self.callsign";
    public static final String UID = "self.uid";
    public static final String TEAM = "self.team";
    public static final String ROLE = "self.role";
    public static final String THEME = "ui.theme";
    public static final String COORD_FORMAT = "ui.coordFormat";
    public static final String MESH_ENABLED = "net.mesh";
    /** Saved TAK Servers, one per line: name, address, port, tls, certificate, trust store (no passwords). */
    public static final String SERVERS = "net.servers";
    public static final String GOOGLE_KEY = "keys.google";
    public static final String BING_KEY = "keys.bing";
    public static final String ION_TOKEN = "keys.ion";

    private final Path file;
    private final Properties props = new Properties();

    public Settings(Path file) {
        this.file = file;
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                // a damaged file must not stop the app; keep a copy so nothing is lost
                LOG.warn("settings file unreadable, starting fresh: {}", e.getMessage());
                try {
                    Files.copy(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // best effort only
                }
            }
        }
        if (get(UID, "").isBlank()) {
            set(UID, "TAS2-" + UUID.randomUUID());
        }
        if (get(CALLSIGN, "").isBlank()) {
            set(CALLSIGN, "TAS-" + get(UID, "").substring(5, 9).toUpperCase(java.util.Locale.ROOT));
        }
    }

    public static Settings load() {
        return new Settings(Product.dataDir().resolve("settings.properties"));
    }

    public synchronized String get(String key, String fallback) {
        return props.getProperty(key, fallback);
    }

    public boolean getBool(String key, boolean fallback) {
        return Boolean.parseBoolean(get(key, Boolean.toString(fallback)));
    }

    public synchronized void set(String key, String value) {
        if (value == null || value.isEmpty()) {
            props.remove(key);
        } else {
            props.setProperty(key, value);
        }
        save();
    }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(), "settings", ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                props.store(out, Product.NAME + " settings");
            }
            restrict(tmp);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("could not save settings to " + file, e);
        }
    }

    private static void restrict(Path p) {
        try {
            Files.setPosixFilePermissions(p, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows keeps the file under the user's profile, which is private already
        }
    }
}
