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

/**
 * User settings in one properties file, written atomically and readable by its owner only. Map service keys
 * ("keys." names) never go in it: they live in the system keychain, read with {@link #key} and saved with
 * {@link #setKey}.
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
    private final Keychain keys;
    // keys read this run, so the keychain is asked once per key; separate from the settings lock, so a
    // keychain waiting on an unlock prompt holds up nothing else
    private final Map<String, String> keyCache = new HashMap<>();
    private final Object keyLock = new Object();

    /** Settings in {@code file}, with keys in a key file beside it; tests use this one. */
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
                // a damaged file must not stop the app; keep a copy so nothing is lost
                LOG.warn("settings file unreadable, starting fresh: {}", e.getMessage());
                try {
                    Files.copy(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // best effort only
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
        // a data folder given with -Dsa.data (tests, a second profile) keeps its keys with it, out of the
        // user's own keychain
        Optional<Keychain> system = Product.customDataDir() ? Optional.empty() : Keychain.system(Product.NAME);
        return new Settings(dir.resolve("settings.properties"),
            system.orElseGet(() -> Keychain.file(dir.resolve("keys.json"))));
    }

    /** True for the settings that hold map service keys. */
    public static boolean isKey(String name) {
        return name.startsWith("keys.");
    }

    /**
     * A map service key, or "" when none is saved. A key the keychain cannot give (locked, prompt dismissed)
     * reads as "" for the rest of the run and stays saved, since an unchanged "" never removes it.
     */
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

    /**
     * Saves a map service key in the keychain; an empty key removes it, and an unchanged one is not written.
     * Fails with the keychain's reason, for the Settings form to show.
     */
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

    /** Where keys are kept, for the hint beside the key fields. */
    public String keysWhere() {
        return keys.where();
    }

    private static void requireKey(String name) {
        if (!isKey(name)) {
            throw new IllegalArgumentException(name + " is not a map service key");
        }
    }

    // Keys that earlier versions wrote into this file, or into the key file while there was no keychain, move
    // into the keychain. Each leaves its old place only once the keychain holds it, and works this run either way.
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
            // Windows keeps the file under the user's profile, which is private already
        }
    }
}
