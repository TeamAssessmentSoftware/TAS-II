package sa.app.gps;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import sa.core.gnss.GnssFix;
import sa.core.gnss.Nmea;
import sa.core.gnss.NmeaFixer;

/** A place GPS fixes come from, read until it closes or fails. */
interface GpsSource {

    /** Short name for the status line, such as the port and speed. */
    String describe();

    /** Reads fixes until the source closes, reporting progress through status. */
    void run(Consumer<GnssFix> fixes, Consumer<String> status) throws IOException;

    /** Stops a run from another thread. */
    void close();

    /** Feeds the NMEA lines of a stream to the fix handler until the stream ends. */
    static void readNmea(InputStream in, String name, Consumer<GnssFix> fixes, Consumer<String> status)
            throws IOException {
        Feed feed = new Feed(name, fixes, status);
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
        String line;
        while ((line = r.readLine()) != null) {
            feed.line(line);
        }
    }

    /** Turns NMEA lines into fixes and reports when sentences arrive without one. */
    final class Feed {
        private final String name;
        private final Consumer<GnssFix> fixes;
        private final Consumer<String> status;
        private final NmeaFixer fixer = new NmeaFixer();
        private long noted;

        Feed(String name, Consumer<GnssFix> fixes, Consumer<String> status) {
            this.name = name;
            this.fixes = fixes;
            this.status = status;
        }

        void line(String line) {
            Nmea.parse(line).ifPresent(s -> fixer.accept(s).ifPresentOrElse(fixes, () -> {
                long now = System.currentTimeMillis();
                if (!fixer.fixed() && now - noted > 2_000) {
                    noted = now;
                    int sats = fixer.satellites();
                    status.accept(name + ": waiting for a fix" + (sats >= 0 ? ", " + sats + " satellites" : ""));
                }
            }));
        }
    }
}
