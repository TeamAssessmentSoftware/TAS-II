package sa.app.plugins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.swing.JComponent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.api.Host;
import sa.api.MapPoint;
import sa.api.Plugin;
import sa.app.Settings;

/** Tests finding, starting and removing plugins in jars. */
class PluginsTest {

    /** A plugin that adds one button and says hello through the host. */
    public static final class Hello implements Plugin {
        @Override
        public String name() {
            return "Hello";
        }

        @Override
        public void start(Host host) {
            host.addButton("Plugins", "Hello", "Says hello", () -> host.notify("hello"));
        }
    }

    // Host that records what a plugin asks for.
    private static final class Recorder implements Host {
        final List<String> calls = new ArrayList<>();
        Runnable button;

        @Override
        public String version() {
            return "test";
        }

        @Override
        public void addButton(String tab, String label, String tooltip, Runnable action) {
            calls.add("button " + tab + "/" + label);
            button = action;
        }

        @Override
        public void showPane(String id, String title, JComponent content, boolean right) {
            calls.add("pane " + id);
        }

        @Override
        public void notify(String message) {
            calls.add("notify " + message);
        }

        @Override
        public MapPoint self() {
            return null;
        }

        @Override
        public List<MapPoint> items() {
            return List.of();
        }

        @Override
        public void putPoint(MapPoint point) {
        }

        @Override
        public void remove(String uid) {
        }

        @Override
        public void onItemsChanged(Runnable listener) {
        }

        @Override
        public void sendCot(String xml) {
        }
    }

    private static Path jar(Path dir, String services) throws IOException {
        Path jar = dir.resolve("plugin.jar");
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream j = new JarOutputStream(out)) {
            if (services != null) {
                j.putNextEntry(new JarEntry("META-INF/services/sa.api.Plugin"));
                j.write(services.getBytes(StandardCharsets.UTF_8));
                j.closeEntry();
            }
        }
        return jar;
    }

    @Test
    void findsAndStartsAPlugin(@TempDir Path dir) throws IOException {
        Path jar = jar(dir, Hello.class.getName() + "\n");
        try (Plugins.Found found = Plugins.discover(jar)) {
            assertThat(found.plugins()).hasSize(1);
            Recorder host = new Recorder();
            found.plugins().get(0).start(host);
            host.button.run();
            assertThat(host.calls).containsExactly("button Plugins/Hello", "notify hello");
        }
        Files.delete(jar);
    }

    @Test
    void aJarWithoutPluginsHasNone(@TempDir Path dir) throws IOException {
        try (Plugins.Found found = Plugins.discover(jar(dir, null))) {
            assertThat(found.plugins()).isEmpty();
        }
    }

    @Test
    void aMissingClassIsReportedAndLeavesTheJarClosed(@TempDir Path dir) throws IOException {
        Path jar = jar(dir, "no.such.Plugin\n");
        assertThatThrownBy(() -> Plugins.discover(jar)).isInstanceOf(IOException.class);
        Files.delete(jar);
    }

    @Test
    void aJarWithNothingRunningCanBeRemovedAtOnce(@TempDir Path dir) throws IOException {
        Path folder = Files.createDirectories(dir.resolve("plugins"));
        Path jar = jar(folder, null);
        Plugins plugins = new Plugins(null, new Settings(dir.resolve("settings.properties")), folder);
        plugins.loadAll(null);
        assertThat(plugins.entries()).extracting(Plugins.Entry::status).containsExactly("No plugin in this jar");
        plugins.remove(jar);
        assertThat(jar).doesNotExist();
        assertThat(plugins.entries()).isEmpty();
    }

    @Test
    void aRemovedRunningPluginIsGoneAfterARestart(@TempDir Path dir) throws IOException {
        Path folder = Files.createDirectories(dir.resolve("plugins"));
        Path jar = jar(folder, Hello.class.getName() + "\n");
        Settings settings = new Settings(dir.resolve("settings.properties"));
        Plugins first = new Plugins(null, settings, folder);
        first.loadAll(null);
        assertThat(first.entries()).extracting(Plugins.Entry::status).containsExactly("Running");
        first.remove(jar);
        first.stopAll();
        Plugins second = new Plugins(null, settings, folder);
        second.loadAll(null);
        assertThat(jar).doesNotExist();
        assertThat(second.entries()).isEmpty();
        assertThat(settings.get(Plugins.DISABLED, "")).isEmpty();
        assertThat(settings.get(Plugins.REMOVE, "")).isEmpty();
    }

    @Test
    void installingATurnedOffJarTurnsItBackOn(@TempDir Path dir) throws IOException {
        Path folder = Files.createDirectories(dir.resolve("plugins"));
        Path source = jar(Files.createDirectories(dir.resolve("download")), Hello.class.getName() + "\n");
        Settings settings = new Settings(dir.resolve("settings.properties"));
        settings.set(Plugins.DISABLED, "plugin.jar");
        Plugins plugins = new Plugins(null, settings, folder);
        plugins.install(source);
        assertThat(plugins.entries()).extracting(Plugins.Entry::status).containsExactly("Running");
        assertThat(settings.get(Plugins.DISABLED, "")).isEmpty();
        plugins.stopAll();
    }
}
