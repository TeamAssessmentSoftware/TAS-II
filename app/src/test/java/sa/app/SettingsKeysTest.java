package sa.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.app.keychain.Keychain;

/** Map service keys stay out of the settings file, and keys saved by older versions move into the keychain. */
class SettingsKeysTest {

    @TempDir
    Path dir;

    /** Stands in for the system keychain; it can be told to refuse reads or writes, as a locked one does. */
    static final class Memory implements Keychain {
        final Map<String, String> saved = new HashMap<>();
        boolean refuseReads;
        boolean refuseWrites;
        int writes;

        @Override
        public String get(String name) throws IOException {
            if (refuseReads) {
                throw new IOException("locked");
            }
            return saved.get(name);
        }

        @Override
        public void put(String name, String secret) throws IOException {
            if (refuseWrites) {
                throw new IOException("locked");
            }
            writes++;
            saved.put(name, secret);
        }

        @Override
        public void remove(String name) throws IOException {
            if (refuseWrites) {
                throw new IOException("locked");
            }
            writes++;
            saved.remove(name);
        }

        @Override
        public String where() {
            return "the test keychain";
        }
    }

    private Path settingsFile(String text) throws IOException {
        Path f = dir.resolve("settings.properties");
        Files.writeString(f, text);
        return f;
    }

    @Test
    void keysInAnOlderSettingsFileMoveToTheKeychain() throws IOException {
        Path f = settingsFile("keys.google=g-123\nself.callsign=VIPER\n");
        Memory chain = new Memory();
        Settings s = new Settings(f, chain);
        assertThat(chain.saved).containsEntry("keys.google", "g-123");
        assertThat(s.key("keys.google")).isEqualTo("g-123");
        assertThat(Files.readString(f)).doesNotContain("keys.google").doesNotContain("g-123").contains("VIPER");
    }

    @Test
    void aKeyTheKeychainRefusesStaysInTheFileAndStillWorks() throws IOException {
        Path f = settingsFile("keys.google=g-123\n");
        Memory chain = new Memory();
        chain.refuseWrites = true;
        Settings s = new Settings(f, chain);
        assertThat(s.key("keys.google")).isEqualTo("g-123");
        assertThat(Files.readString(f)).contains("keys.google=g-123");
    }

    @Test
    void savedKeysGoToTheKeychainAndNeverToTheFile() throws IOException {
        Memory chain = new Memory();
        Path f = dir.resolve("settings.properties");
        Settings s = new Settings(f, chain);
        s.setKey(Settings.ION_TOKEN, "  tok-1  ");
        assertThat(chain.saved).containsEntry(Settings.ION_TOKEN, "tok-1");
        assertThat(Files.readString(f)).doesNotContain("tok-1").doesNotContain(Settings.ION_TOKEN);
        int writes = chain.writes;
        s.setKey(Settings.ION_TOKEN, "tok-1");
        assertThat(chain.writes).as("an unchanged key is not written again").isEqualTo(writes);
        s.setKey(Settings.ION_TOKEN, "");
        assertThat(chain.saved).doesNotContainKey(Settings.ION_TOKEN);
        assertThat(s.key(Settings.ION_TOKEN)).isEmpty();
    }

    @Test
    void aKeyFileMovesIntoAKeychainTheComputerHasGained() throws IOException {
        Keychain.file(dir.resolve("keys.json")).put("keys.bing", "b-9");
        Memory chain = new Memory();
        Settings s = new Settings(dir.resolve("settings.properties"), chain);
        assertThat(chain.saved).containsEntry("keys.bing", "b-9");
        assertThat(s.key("keys.bing")).isEqualTo("b-9");
        assertThat(dir.resolve("keys.json")).doesNotExist();
    }

    @Test
    void aKeyTheKeychainCannotReadIsNotRemovedBySavingTheForm() {
        Memory chain = new Memory();
        chain.saved.put(Settings.GOOGLE_KEY, "g-123");
        chain.refuseReads = true;
        Settings s = new Settings(dir.resolve("settings.properties"), chain);
        assertThat(s.key(Settings.GOOGLE_KEY)).isEmpty();
        // the form saves what it showed, an empty field nobody touched
        s.setKey(Settings.GOOGLE_KEY, "");
        assertThat(chain.saved).containsEntry(Settings.GOOGLE_KEY, "g-123");
    }

    @Test
    void keysCannotGoThroughOrdinarySettings() {
        Settings s = new Settings(dir.resolve("settings.properties"), new Memory());
        assertThatThrownBy(() -> s.set(Settings.GOOGLE_KEY, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.get(Settings.GOOGLE_KEY, "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theDataFoldersAreOwnerOnly() throws IOException {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path data = dir.resolve("data");
        Path cache = Files.createDirectories(dir.resolve("cache"));
        Product.makePrivate(data, cache);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(data))).isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(cache))).isEqualTo("rwx------");
    }
}
