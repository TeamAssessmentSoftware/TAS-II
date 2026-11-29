package sa.app.ui;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Opens web pages in the default browser, using xdg-open where Java cannot. */
public final class Browser {

    // Where systems install xdg-open, so a program of that name earlier in PATH is never run instead.
    private static final List<Path> OPENERS = List.of(Path.of("/usr/bin/xdg-open"), Path.of("/usr/local/bin/xdg-open"),
        Path.of("/bin/xdg-open"), Path.of("/run/current-system/sw/bin/xdg-open"));

    private Browser() {
    }

    /** Opens an https address and throws if no browser starts, so call it off the event thread. */
    public static void open(String url) throws IOException {
        URI uri = URI.create(url);
        if (!"https".equals(uri.getScheme())) {
            throw new IOException("only https addresses open in a browser");
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(uri);
            return;
        }
        Path opener = OPENERS.stream().filter(Files::isExecutable).findFirst()
            .orElseThrow(() -> new IOException("no xdg-open was found to start a browser"));
        Process p = new ProcessBuilder(opener.toString(), uri.toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            // xdg-open may wait for the browser to exit, so still running after five seconds counts as success.
            if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() != 0) {
                throw new IOException("xdg-open found no browser (exit " + p.exitValue() + ")");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
