package sa.app.keychain;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.LoggerFactory;

/** Store for map service keys, backed by the system keychain or a private file. */
public interface Keychain {

    /** Returns the secret saved under a name, or null. */
    String get(String name) throws IOException;

    /** Saves a secret under a name. */
    void put(String name, String secret) throws IOException;

    /** Removes the secret under a name if there is one. */
    void remove(String name) throws IOException;

    /** Short description of where secrets are kept. */
    String where();

    /** Returns the system keychain, or empty when it is missing or does not answer. */
    static Optional<Keychain> system(String service) {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        try {
            Keychain k = os.contains("win") ? new WindowsCredentials(service)
                : os.contains("mac") ? new MacKeychain(service) : new SecretService(service);
            k.get("probe");
            return Optional.of(k);
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(Keychain.class).info("no system keychain, keys go to a private file: {}",
                e.getMessage());
            return Optional.empty();
        }
    }

    /** The key file used where there is no keychain. */
    static KeyFile file(Path path) {
        return new KeyFile(path);
    }
}
