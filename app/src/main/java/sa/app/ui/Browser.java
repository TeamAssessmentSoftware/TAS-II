package sa.app.ui;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.TimeUnit;

/** Opens web pages in the default browser, using xdg-open where Java cannot. */
public final class Browser {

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
        Process p = new ProcessBuilder("xdg-open", uri.toString())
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
