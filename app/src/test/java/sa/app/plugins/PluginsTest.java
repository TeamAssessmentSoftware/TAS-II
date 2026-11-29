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

/** Tests finding plugins in jars through the service loader. */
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
        List<Plugin> found = Plugins.discover(jar(dir, Hello.class.getName() + "\n"));
        assertThat(found).hasSize(1);
        Recorder host = new Recorder();
        found.get(0).start(host);
        host.button.run();
        assertThat(host.calls).containsExactly("button Plugins/Hello", "notify hello");
    }

    @Test
    void aJarWithoutPluginsHasNone(@TempDir Path dir) throws IOException {
        assertThat(Plugins.discover(jar(dir, null))).isEmpty();
    }

    @Test
    void aMissingClassIsReported(@TempDir Path dir) {
        assertThatThrownBy(() -> Plugins.discover(jar(dir, "no.such.Plugin\n"))).isInstanceOf(IOException.class);
    }
}
