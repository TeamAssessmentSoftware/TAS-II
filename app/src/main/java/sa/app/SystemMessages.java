package sa.app;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.SwingUtilities;

/** Notifications, warnings and errors, kept for the System Messages console. */
public final class SystemMessages {

    /** How serious a message is. */
    public enum Level { INFO, WARN, ERROR }

    /** One console line and the exception that came with it, if any. */
    public record Message(Instant at, Level level, String text, String cause) {
    }

    private static final int MAX = 1000;
    // A simple-logger line such as "[sa-render] WARN sa.engine.GlobeEngine - tile failed".
    private static final Pattern LINE = Pattern.compile("^\\[([^\\]]*)] (TRACE|DEBUG|INFO|WARN|ERROR) (\\S+) - (.*)$");
    // The first line of a stack trace, such as "java.util.zip.ZipException: bad header".
    private static final Pattern CAUSE = Pattern.compile("^(?:Caused by: )?([\\w.$]+(?:Exception|Error|Throwable))(?::.*)?$");

    private final List<Message> messages = new ArrayList<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean lastWasKept;

    /** Copies everything written to standard error into this log as well. */
    public void captureStandardError() {
        PrintStream original = System.err;
        System.setErr(new PrintStream(new LineTee(original), true, StandardCharsets.UTF_8));
    }

    /** Adds a message from any thread. */
    public void add(Level level, String text) {
        SwingUtilities.invokeLater(() -> {
            messages.add(new Message(Instant.now(), level, text, null));
            trim();
            lastWasKept = true;
            fire();
        });
    }

    /** Reports something that went wrong in a named part of the app. */
    public void error(String part, String text) {
        add(Level.ERROR, "[" + part + "]: " + text);
    }

    /** Reports something worth knowing from a named part of the app. */
    public void info(String part, String text) {
        add(Level.INFO, "[" + part + "]: " + text);
    }

    public List<Message> all() {
        return List.copyOf(messages);
    }

    /** Number of messages kept. */
    public int count() {
        return messages.size();
    }

    public void clear() {
        messages.clear();
        fire();
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    // Keeps warnings and errors from one log line, and names the exception that follows one.
    void line(String raw) {
        String text = raw.stripTrailing();
        if (text.isEmpty()) {
            return;
        }
        Matcher m = LINE.matcher(text);
        if (m.matches()) {
            String level = m.group(2);
            lastWasKept = level.equals("WARN") || level.equals("ERROR");
            if (lastWasKept) {
                String logger = m.group(3);
                String shortName = logger.substring(logger.lastIndexOf('.') + 1);
                Message msg = new Message(Instant.now(), Level.valueOf(level), "[" + shortName + "]: " + m.group(4), null);
                SwingUtilities.invokeLater(() -> {
                    messages.add(msg);
                    trim();
                    fire();
                });
            }
            return;
        }
        Matcher c = CAUSE.matcher(text);
        if (lastWasKept && c.matches()) {
            String name = c.group(1).substring(c.group(1).lastIndexOf('.') + 1);
            SwingUtilities.invokeLater(() -> {
                int last = messages.size() - 1;
                if (last >= 0 && messages.get(last).cause() == null) {
                    Message was = messages.get(last);
                    messages.set(last, new Message(was.at(), was.level(), was.text(), name));
                    fire();
                }
            });
        }
    }

    private void trim() {
        while (messages.size() > MAX) {
            messages.remove(0);
        }
    }

    private void fire() {
        listeners.forEach(Runnable::run);
    }

    /** Passes bytes on to the real stream and hands each finished line to the log. */
    private final class LineTee extends OutputStream {
        private final PrintStream out;
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

        LineTee(PrintStream out) {
            this.out = out;
        }

        @Override
        public synchronized void write(int b) {
            out.write(b);
            collect(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            out.write(b, off, len);
            for (int i = off; i < off + len; i++) {
                collect(b[i]);
            }
        }

        private void collect(int b) {
            if (b == '\n') {
                flushLine();
            } else if (pending.size() < 64 * 1024) {
                pending.write(b);
            }
        }

        @Override
        public void flush() {
            out.flush();
        }

        private void flushLine() {
            String text = pending.toString(StandardCharsets.UTF_8);
            pending.reset();
            try {
                line(text);
            } catch (RuntimeException e) {
                out.println("system messages: " + e);
            }
        }
    }
}
