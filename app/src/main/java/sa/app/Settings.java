package sa.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.keychain.KeyFile;
import sa.app.keychain.Keychain;

/** User settings in a private properties file, with map keys kept in the keychain. */
public final class Settings {

    private static final Logger LOG = LoggerFactory.getLogger(Settings.class);

    public static final String CALLSIGN = "self.callsign";
    public static final String UID = "self.uid";
    public static final String TEAM = "self.team";
    public static final String ROLE = "self.role";
    public static final String THEME = "ui.theme";
    public static final String COORD_FORMAT = "ui.coordFormat";
    public static final String MAP_DETAIL = "map.detail";
    public static final String MESH_ENABLED = "net.mesh";
    /** Saved TAK Servers, one per line. */
    public static final String SERVERS = "net.servers";
    public static final String CONTACT_GROUPS = "contacts.groups";
    public static final String GOOGLE_KEY = "keys.google";
    public static final String BING_KEY = "keys.bing";
    public static final String ION_TOKEN = "keys.ion";
    // Display Preferences that TAKX also has.
    public static final String NOTIFY_POPUPS = "ui.notificationPopups";
    public static final String NOTIFY_MILLIS = "ui.notificationMillis";
    public static final String SHOW_SHAPE_LABELS = "ui.showShapeLabels";
    public static final String RADIAL_CENTER = "ui.radialCenterOnClick";
    public static final String REPORT_ON = "sa.report";
    public static final String REPORT_SECONDS = "sa.reportSeconds";
    public static final String REPORT_DYNAMIC = "sa.reportDynamic";
    public static final String RANGE_UNITS = "ui.rangeUnits";
    public static final String BEARING_UNITS = "ui.bearingUnits";
    public static final String TRACK_COLOR = "tracks.color";
    public static final String TRACK_WIDTH = "tracks.width";
    public static final String TRACK_STEP = "tracks.minStep";
    public static final String SELF_TYPE = "self.type";
    public static final String EMAIL = "self.email";
    public static final String URN = "self.urn";
    public static final String EXPIRE_STALE = "control.expireOnStale";
    public static final String EXPIRE_UNKNOWN = "control.expireUnknown";
    public static final String EXPIRE_MINUTES = "control.expireMinutes";
    public static final String NORTH_REFERENCE = "ui.northReference";
    public static final String ALTITUDE_UNITS = "ui.altitudeUnits";
    public static final String SPEED_UNITS = "ui.speedUnits";
    public static final String DEVICE_TRACK_RECORD = "deviceTrack.record";
    public static final String DEVICE_TRACK_COLOR = "deviceTrack.color";
    public static final String DEVICE_TRACK_WIDTH = "deviceTrack.width";
    public static final String BLOODHOUND_COLOR = "bloodhound.color";
    public static final String BLOODHOUND_OUTER = "bloodhound.outerMeters";
    public static final String BLOODHOUND_INNER = "bloodhound.innerMeters";
    public static final String PACKAGES_LOAD_ON_IMPORT = "packages.loadOnImport";
    public static final String DATASYNC_REFRESH_MINUTES = "datasync.refreshMinutes";
    public static final String SYMBOL_AFFILIATION = "mil2525.affiliation";
    public static final String NET_PORTS = "net.ports";
    public static final String TRUST_SYSTEM_CAS = "net.trustSystemCas";

    private final Path file;
    private final Properties props = new Properties();
    private final Keychain keys;
    // Keys read this run, guarded by their own lock.
    private final Map<String, String> keyCache = new HashMap<>();
    private final Object keyLock = new Object();

    /** Settings in a file, with keys in a key file beside it. */
    public Settings(Path file) {
        this(file, Keychain.file(file.resolveSibling("keys.json")));
    }

    public Settings(Path file, Keychain keys) {
        this.file = file;
        this.keys = keys;
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                props.load(in);
            } catch (IOException e) {
                // Keeps a copy of a damaged file and starts fresh.
                LOG.warn("settings file unreadable, starting fresh: {}", e.getMessage());
                try {
                    Files.copy(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // Best effort.
                }
            }
        }
        moveKeys(Keychain.file(file.resolveSibling("keys.json")));
        if (get(UID, "").isBlank()) {
            set(UID, "TAS2-" + UUID.randomUUID());
        }
        if (get(CALLSIGN, "").isBlank()) {
            set(CALLSIGN, "TAS-" + get(UID, "").substring(5, 9).toUpperCase(java.util.Locale.ROOT));
        }
    }

    public static Settings load() {
        Path dir = Product.dataDir();
        // A custom data folder keeps its keys in its own key file.
        Optional<Keychain> system = Product.customDataDir() ? Optional.empty() : Keychain.system(Product.NAME);
        return new Settings(dir.resolve("settings.properties"),
            system.orElseGet(() -> Keychain.file(dir.resolve("keys.json"))));
    }

    /** True for the settings that hold map service keys. */
    public static boolean isKey(String name) {
        return name.startsWith("keys.");
    }

    /** Returns a map service key, or an empty string when none is saved or the keychain cannot be read. */
    public String key(String name) {
        requireKey(name);
        synchronized (keyLock) {
            if (!keyCache.containsKey(name)) {
                String value = "";
                try {
                    String saved = keys.get(name);
                    value = saved == null ? "" : saved;
                } catch (IOException e) {
                    LOG.warn("could not read {} from {}: {}", name, keys.where(), e.getMessage());
                }
                keyCache.put(name, value);
            }
            return keyCache.get(name);
        }
    }

    /** Saves a map service key in the keychain, removing it when empty. */
    public void setKey(String name, String value) {
        requireKey(name);
        String v = value == null ? "" : value.strip();
        synchronized (keyLock) {
            if (v.equals(keyCache.get(name))) {
                return;
            }
            try {
                if (v.isEmpty()) {
                    keys.remove(name);
                } else {
                    keys.put(name, v);
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Could not save the key in " + keys.where() + ": " + e.getMessage(), e);
            }
            keyCache.put(name, v);
        }
    }

    /** Describes where keys are kept. */
    public String keysWhere() {
        return keys.where();
    }

    private static void requireKey(String name) {
        if (!isKey(name)) {
            throw new IllegalArgumentException(name + " is not a map service key");
        }
    }

    // Moves keys from older settings and key files into the keychain.
    private void moveKeys(KeyFile keyFile) {
        boolean changed = false;
        for (String name : List.copyOf(props.stringPropertyNames())) {
            if (isKey(name) && moveKey(name, props.getProperty(name))) {
                props.remove(name);
                changed = true;
            }
        }
        if (changed) {
            save();
        }
        if (keys instanceof KeyFile || !keyFile.exists()) {
            return;
        }
        try {
            boolean all = true;
            for (Map.Entry<String, String> e : keyFile.all().entrySet()) {
                all &= moveKey(e.getKey(), e.getValue());
            }
            if (all) {
                keyFile.delete();
            }
        } catch (IOException e) {
            LOG.warn("could not move the keys in {}: {}", keyFile, e.getMessage());
        }
    }

    private boolean moveKey(String name, String value) {
        keyCache.put(name, value);
        try {
            keys.put(name, value);
            return true;
        } catch (IOException e) {
            LOG.warn("could not move {} to {}: {}", name, keys.where(), e.getMessage());
            return false;
        }
    }

    public synchronized String get(String key, String fallback) {
        if (isKey(key)) {
            throw new IllegalArgumentException(key + " is a map service key; read it with key()");
        }
        return props.getProperty(key, fallback);
    }

    public boolean getBool(String key, boolean fallback) {
        return Boolean.parseBoolean(get(key, Boolean.toString(fallback)));
    }

    /** A whole number setting, or the fallback when it is missing or not a number. */
    public long getLong(String key, long fallback) {
        try {
            return Long.parseLong(get(key, Long.toString(fallback)).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public synchronized void set(String key, String value) {
        if (isKey(key)) {
            throw new IllegalArgumentException(key + " is a map service key; save it with setKey()");
        }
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
            // Windows profiles are already private.
        }
    }
}
