package sa.app.plugins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.app.Settings;

/** Tests downloading plugins from a local server. */
class PluginStoreTest {

    @TempDir
    Path dir;
    private HttpServer server;
    private String base;
    private byte[] jar;
    private String sum;

    @BeforeEach
    void start() throws IOException {
        jar = jar("one");
        sum = PluginStore.sha256(jar);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", x -> {
            byte[] body = x.getRequestURI().getPath().endsWith("index.json")
                ? ("{\"files\":[{\"file\":\"uas.jar\",\"sha256\":\"" + sum + "\",\"name\":\"UAS\"},"
                    + "{\"file\":\"../bad.jar\",\"sha256\":\"0\"}]}").getBytes(StandardCharsets.UTF_8) : jar;
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static byte[] jar(String text) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JarOutputStream j = new JarOutputStream(out)) {
            j.putNextEntry(new JarEntry(text));
            j.closeEntry();
        }
        return out.toByteArray();
    }

    @Test
    void installsUpdatesAndRespectsRemoval() throws IOException {
        Settings settings = new Settings(dir.resolve("settings.properties"));
        Path folder = dir.resolve("plugins");
        Path own = folder.resolve("uas.jar");
        Plugins plugins = new Plugins(null, settings, folder);
        plugins.loadAll(null);
        PluginStore.sync(plugins, settings, base, Runnable::run);
        assertThat(own).hasBinaryContent(jar);

        jar = jar("two");
        sum = PluginStore.sha256(jar);
        PluginStore.sync(plugins, settings, base, Runnable::run);
        plugins.stopAll();
        plugins.loadAll(null);
        assertThat(own).hasBinaryContent(jar);

        plugins.remove(own);
        PluginStore.sync(plugins, settings, base, Runnable::run);
        assertThat(own).doesNotExist();
    }

    @Test
    void aWrongChecksumIsRefused() {
        sum = "0".repeat(64);
        assertThatThrownBy(() -> PluginStore.download(base, PluginStore.list(base).get(0)))
            .isInstanceOf(IOException.class).hasMessageContaining("checksum");
    }

    @Test
    void unsafeFileNamesAreIgnored() throws IOException {
        assertThat(PluginStore.list(base)).extracting(PluginStore.Item::file).containsExactly("uas.jar");
    }
}
