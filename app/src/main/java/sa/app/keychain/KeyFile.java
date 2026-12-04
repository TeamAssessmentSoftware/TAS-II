package sa.app.keychain;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/** Owner-only JSON file for map keys where there is no keychain. */
public final class KeyFile implements Keychain {

    private final Path file;

    KeyFile(Path file) {
        this.file = file;
    }

    @Override
    public synchronized String get(String name) throws IOException {
        return read().get(name);
    }

    @Override
    public synchronized void put(String name, String secret) throws IOException {
        Map<String, String> all = read();
        all.put(name, secret);
        write(all);
    }

    @Override
    public synchronized void remove(String name) throws IOException {
        Map<String, String> all = read();
        if (all.remove(name) != null) {
            write(all);
        }
    }

    @Override
    public String where() {
        return "a file only your account can read";
    }

    public boolean exists() {
        return Files.isRegularFile(file);
    }

    /** Returns every key in the file. */
    public synchronized Map<String, String> all() throws IOException {
        return read();
    }

    /** Deletes the file. */
    public synchronized void delete() throws IOException {
        Files.deleteIfExists(file);
    }

    private Map<String, String> read() throws IOException {
        Map<String, String> all = new TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return all;
        }
        try {
            for (Map.Entry<String, JsonElement> e : JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                    .entrySet()) {
                all.put(e.getKey(), e.getValue().getAsString());
            }
        } catch (JsonParseException | IllegalStateException | UnsupportedOperationException e) {
            throw new IOException(file + " is not a key file", e);
        }
        return all;
    }

    private void write(Map<String, String> all) throws IOException {
        if (all.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        JsonObject o = new JsonObject();
        all.forEach(o::addProperty);
        Files.createDirectories(file.getParent());
        // Temp files start owner-only.
        Path tmp = Files.createTempFile(file.getParent(), "keys", ".tmp");
        try {
            Files.writeString(tmp, o.toString());
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
