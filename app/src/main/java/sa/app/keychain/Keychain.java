package sa.app.keychain;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.LoggerFactory;

/**
 * Where map service keys are kept instead of the settings file: the Secret Service on Linux, the login
 * keychain on macOS and Credential Manager on Windows. Settings reads and writes every key through one of these.
 */
public interface Keychain {

    /** The secret saved under {@code name}, or null when there is none. */
    String get(String name) throws IOException;

    /** Saves {@code secret} under {@code name} in place of anything saved there before. */
    void put(String name, String secret) throws IOException;

    /** Forgets the secret under {@code name}; nothing happens when there is none. */
    void remove(String name) throws IOException;

    /** Where the secrets are, in a few plain words for the hint beside the key fields. */
    String where();

    /**
     * This computer's keychain, with every secret filed under {@code service}, or empty when it has none, such
     * as a Linux desktop without a Secret Service. It is asked once for a secret that does not exist, so a
     * keychain that cannot answer shows up here and not at the first key.
     */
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
