package sa.app.plugins;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.Product;
import sa.app.Settings;

/** Downloads plugins from the Team Assessment Software server into the user's plugins folder. */
public final class PluginStore {

    /** A plugin the server offers. */
    public record Item(String file, String sha256, String name, String version, String description) {
        @Override
        public String toString() {
            return name + " " + version;
        }
    }

    public static final String BASE = "https://tas-services.pages.dev/tas2/plugins/";
    static final String OFFERED = "plugins.offered";
    private static final Logger LOG = LoggerFactory.getLogger(PluginStore.class);

    private PluginStore() {
    }

    /** Installs new plugins and fetches updates in the background, unless updates are off. */
    public static void atLaunch(Plugins plugins, Settings settings) {
        if (System.getenv("SA_NO_UPDATE") != null || !Product.VERSION.matches("[0-9]+(\\.[0-9]+)*")) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                sync(plugins, settings, BASE, SwingUtilities::invokeLater);
            } catch (IOException | RuntimeException e) {
                LOG.info("plugin download skipped: {}", e.toString());
            }
        }, "sa-plugins");
        t.setDaemon(true);
        t.start();
    }

    static void sync(Plugins plugins, Settings settings, String base, Consumer<Runnable> ui) throws IOException {
        Set<String> offered = names(settings, OFFERED);
        Set<String> off = names(settings, Plugins.DISABLED);
        for (Item item : list(base)) {
            Path own = plugins.folder().resolve(item.file());
            if (offered.contains(item.file())) {
                if (Files.exists(own) && !sha256(Files.readAllBytes(own)).equals(item.sha256())) {
                    plugins.stage(download(base, item));
                }
                continue;
            }
            String stem = item.file().replaceFirst("\\.jar$", "-");
            boolean turnedOff = off.stream().anyMatch(f -> f.startsWith(stem));
            boolean present = Files.exists(own)
                || plugins.entries().stream().anyMatch(e -> e.name().equals(item.name()));
            if (turnedOff || present) {
                continue;
            }
            Path jar = download(base, item);
            ui.accept(() -> {
                try {
                    plugins.install(jar);
                    Set<String> now = names(settings, OFFERED);
                    now.add(item.file());
                    settings.set(OFFERED, String.join(",", now));
                } catch (IOException e) {
                    LOG.warn("could not install {}", item, e);
                }
            });
        }
    }

    /** The plugins the server offers. */
    public static List<Item> list(String base) throws IOException {
        return parse(new String(get(base + "index.json"), StandardCharsets.UTF_8));
    }

    static List<Item> parse(String json) throws IOException {
        List<Item> out = new ArrayList<>();
        try {
            for (JsonElement e : JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("files")) {
                JsonObject o = e.getAsJsonObject();
                String file = o.get("file").getAsString();
                if (file.matches("[A-Za-z0-9][A-Za-z0-9._-]*\\.jar")) {
                    out.add(new Item(file, o.get("sha256").getAsString(), text(o, "name", file), text(o, "version", ""),
                        text(o, "description", "")));
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("The plugin list could not be read", e);
        }
        return out;
    }

    private static String text(JsonObject o, String key, String fallback) {
        return o.has(key) ? o.get(key).getAsString() : fallback;
    }

    /** Downloads a plugin to a temporary folder and checks it against the list. */
    public static Path download(String base, Item item) throws IOException {
        byte[] body = get(base + item.file());
        if (!sha256(body).equals(item.sha256())) {
            throw new IOException(item.file() + " does not match its checksum");
        }
        Path jar = Files.createTempDirectory("tas-ii-plugin").resolve(item.file());
        Files.write(jar, body);
        jar.toFile().deleteOnExit();
        jar.getParent().toFile().deleteOnExit();
        return jar;
    }

    public static byte[] get(String url) throws IOException {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
            .header("User-Agent", Product.userAgent()).build();
        try {
            HttpResponse<byte[]> res = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() != 200) {
                throw new IOException("The server answered " + res.statusCode());
            }
            return res.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("The download was interrupted", e);
        }
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Set<String> names(Settings settings, String key) {
        Set<String> names = new LinkedHashSet<>(Arrays.asList(settings.get(key, "").split(",")));
        names.removeIf(String::isBlank);
        return names;
    }
}
