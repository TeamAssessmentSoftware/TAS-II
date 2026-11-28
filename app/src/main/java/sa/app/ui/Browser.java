package sa.app.ui;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;

/**
 * Opens web pages in the user's browser, for links such as "Get a key" in Tool Preferences. Java's own
 * browse action is missing on many Linux desktops, so there the address goes to xdg-open instead.
 */
public final class Browser {

    private Browser() {
    }

    /** Opens an https address, or throws when no browser could be started. Blocks briefly; keep it off the EDT. */
    public static void open(String url) throws IOException {
        URI uri = URI.create(url);
        if (!"https".equals(uri.getScheme())) {
            throw new IOException("only https addresses open in a browser");
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(uri);
            return;
        }
        // the address is one argument, never parsed by a shell
        Process p = new ProcessBuilder("xdg-open", uri.toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            // xdg-open can wait for a browser it started to close, so still running after a few seconds is success
            if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() != 0) {
                throw new IOException("xdg-open found no browser (exit " + p.exitValue() + ")");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
