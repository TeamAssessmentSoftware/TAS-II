package sa.app.keychain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * The keychains keep, replace and forget a key. The system one is tested only where SA_TEST_KEYCHAIN=1 says a
 * throwaway keychain is set up (CI, or a private D-Bus session on Linux), so a test never touches a user's own.
 */
class KeychainTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "SA_TEST_KEYCHAIN", matches = "1")
    void theSystemKeychainKeepsReplacesAndForgetsAKey() throws IOException {
        // a service name of its own, so nothing a real TAS II saved can be touched
        Keychain k = Keychain.system("TAS II test " + UUID.randomUUID())
            .orElseThrow(() -> new AssertionError("no system keychain answered"));
        String name = "keys.test";
        System.out.println("testing " + k.where() + " on bus " + System.getenv("DBUS_SESSION_BUS_ADDRESS"));
        try {
            assertThat(k.get(name)).isNull();
            k.put(name, "first ✓ key");
            assertThat(k.get(name)).isEqualTo("first ✓ key");
            k.put(name, "second");
            assertThat(k.get(name)).isEqualTo("second");
            k.remove(name);
            assertThat(k.get(name)).isNull();
            k.remove(name);
        } finally {
            k.remove(name);
        }
    }

    @Test
    void theKeyFileKeepsKeysWhereOnlyItsOwnerCanReadThem(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("keys.json");
        KeyFile k = Keychain.file(file);
        assertThat(k.get("keys.google")).isNull();
        k.put("keys.google", "g-123");
        k.put("keys.ion", "tok");
        assertThat(k.get("keys.google")).isEqualTo("g-123");
        assertThat(k.all()).containsOnlyKeys("keys.google", "keys.ion");
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        }
        k.remove("keys.google");
        k.remove("keys.ion");
        assertThat(file).doesNotExist();
    }

    @Test
    void aDamagedKeyFileIsReportedAndLeftAlone(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("keys.json");
        Files.writeString(file, "not json");
        assertThatThrownBy(() -> Keychain.file(file).get("keys.google")).isInstanceOf(IOException.class);
        assertThat(Files.readString(file)).isEqualTo("not json");
    }
}
