package sa.app.update;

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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Checks GitHub for a newer release and installs it with the install command for this computer. */
public final class Updater {

    public static final String REPO = "TeamAssessmentSoftware/TAS-II";
    private static final Logger LOG = LoggerFactory.getLogger(Updater.class);
    private static final Duration RETRY_AFTER = Duration.ofHours(24);

    /** How this copy was installed, which decides the install command. */
    public enum Kind { LINUX_SYSTEM, APPIMAGE, WINDOWS, MAC, NONE }

    /** A published release and the folder its files download from. */
    public record Release(String version, String tag) {
        public String base() {
            return "https://github.com/" + REPO + "/releases/download/" + tag;
        }
    }

    private Updater() {
    }

    /** True when candidate is a higher dotted version number than current. */
    public static boolean newer(String candidate, String current) {
        String[] a = strip(candidate).split("\\.");
        String[] b = strip(current).split("\\.");
        try {
            for (int i = 0; i < Math.max(a.length, b.length); i++) {
                int x = i < a.length ? Integer.parseInt(a[i]) : 0;
                int y = i < b.length ? Integer.parseInt(b[i]) : 0;
                if (x != y) {
                    return x > y;
                }
            }
        } catch (NumberFormatException e) {
            return false;
        }
        return false;
    }

    private static String strip(String v) {
        String s = v == null ? "" : v.trim();
        return s.startsWith("v") || s.startsWith("V") ? s.substring(1) : s;
    }

    /** Reads the release from a GitHub latest release response. */
    public static Optional<Release> parse(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            if (!o.has("tag_name") || o.has("draft") && o.get("draft").getAsBoolean()) {
                return Optional.empty();
            }
            String tag = o.get("tag_name").getAsString();
            return tag.matches("v?[0-9]+(\\.[0-9]+)*") ? Optional.of(new Release(strip(tag), tag)) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Install kind from the operating system, the launcher path, the AppImage path and the Windows app folder. */
    public static Kind kind(String os, String appPath, String appImage, String localAppData) {
        String o = os.toLowerCase(Locale.ROOT);
        if (o.contains("linux") && appImage != null && !appImage.isBlank()) {
            return Kind.APPIMAGE;
        }
        if (appPath == null || appPath.isBlank()) {
            return Kind.NONE;
        }
        String p = appPath.replace('\\', '/');
        if (o.contains("linux") && p.startsWith("/opt/tas-ii/")) {
            return Kind.LINUX_SYSTEM;
        }
        if (o.contains("win") && localAppData != null && !localAppData.isBlank()
            && p.toLowerCase(Locale.ROOT).startsWith((localAppData.replace('\\', '/') + "/Programs/TAS II/")
                .toLowerCase(Locale.ROOT))) {
            return Kind.WINDOWS;
        }
        if (o.contains("mac") && p.contains("/TAS II.app/")) {
            return Kind.MAC;
        }
        return Kind.NONE;
    }

    /** Command that waits for this process to end, installs the release and starts TAS II again. */
    public static List<String> command(Kind kind, Release r, long pid, String appPath, String appImage) {
        List<String> cmd = new ArrayList<>();
        switch (kind) {
            case LINUX_SYSTEM, MAC, APPIMAGE -> {
                cmd.addAll(List.of("sh", "-c", Scripts.POSIX, "tas-ii-update", kind.name(), Long.toString(pid),
                    r.base(), r.version(), kind == Kind.APPIMAGE ? appImage : appPath));
            }
            case WINDOWS -> {
                cmd.addAll(List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-WindowStyle", "Hidden", "-Command", Scripts.windows(pid, r.base(), appPath)));
            }
            case NONE -> {
            }
        }
        return cmd;
    }

    /** True when this version was already tried within the retry window, so a failing install cannot loop. */
    public static boolean triedRecently(Path stateFile, String version, Instant now) {
        try {
            String[] parts = Files.readString(stateFile, StandardCharsets.UTF_8).trim().split("\\s+");
            return parts.length == 2 && parts[0].equals(version)
                && Duration.between(Instant.ofEpochSecond(Long.parseLong(parts[1])), now).compareTo(RETRY_AFTER) < 0;
        } catch (IOException | NumberFormatException e) {
            return false;
        }
    }

    /** Remembers that an install of this version started. */
    public static void markTried(Path stateFile, String version, Instant now) {
        try {
            Files.createDirectories(stateFile.getParent());
            Files.writeString(stateFile, version + " " + now.getEpochSecond(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("could not record the update attempt: {}", e.getMessage());
        }
    }

    /** Asks GitHub for the latest release, giving up quickly when offline. */
    public static Optional<Release> latest(String userAgent) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + REPO
                    + "/releases/latest"))
                .timeout(Duration.ofSeconds(8))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", userAgent)
                .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() == 200 ? parse(res.body()) : Optional.empty();
        } catch (IOException e) {
            LOG.info("update check skipped: {}", e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** Checks in the background at launch and, when a newer release is out, installs it and restarts. */
    public static void atLaunch(String current, String userAgent, Path dataDir, java.util.function.Consumer<String> say,
                                Runnable quit) {
        if (System.getenv("SA_NO_UPDATE") != null || !current.matches("[0-9]+(\\.[0-9]+)*")) {
            return;
        }
        Thread t = new Thread(() -> latest(userAgent).filter(r -> newer(r.version(), current)).ifPresent(r -> {
            Kind kind = kind(System.getProperty("os.name"), System.getProperty("jpackage.app-path"),
                System.getenv("APPIMAGE"), System.getenv("LOCALAPPDATA"));
            Path state = dataDir.resolve("update-attempt");
            if (kind == Kind.NONE || triedRecently(state, r.version(), Instant.now())) {
                javax.swing.SwingUtilities.invokeLater(() -> say.accept("TAS II " + r.version()
                    + " is available from github.com/" + REPO + "/releases"));
                return;
            }
            String app = kind == Kind.APPIMAGE ? System.getenv("APPIMAGE") : System.getProperty("jpackage.app-path");
            List<String> cmd = command(kind, r, ProcessHandle.current().pid(), app, System.getenv("APPIMAGE"));
            markTried(state, r.version(), Instant.now());
            if (!launch(cmd, dataDir.resolve("update.log"))) {
                return;
            }
            LOG.info("installing TAS II {} with the {} install command", r.version(), kind);
            javax.swing.SwingUtilities.invokeLater(() -> {
                say.accept("Updating to TAS II " + r.version() + ". TAS II closes now and opens again when the"
                    + " install is done.");
                javax.swing.Timer close = new javax.swing.Timer(5000, e -> quit.run());
                close.setRepeats(false);
                close.start();
            });
        }), "sa-update");
        t.setDaemon(true);
        t.start();
    }

    /** Starts the install command detached so it outlives this process, logging to the given file. */
    public static boolean launch(List<String> cmd, Path log) {
        try {
            List<String> full = new ArrayList<>();
            if (!cmd.isEmpty() && cmd.get(0).equals("sh") && Files.isExecutable(Path.of("/usr/bin/setsid"))) {
                full.add("/usr/bin/setsid");
            }
            full.addAll(cmd);
            Files.createDirectories(log.getParent());
            new ProcessBuilder(full).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(
                log.toFile())).redirectInput(ProcessBuilder.Redirect.from(nullDevice())).start();
            return true;
        } catch (IOException e) {
            LOG.warn("could not start the update: {}", e.getMessage());
            return false;
        }
    }

    private static java.io.File nullDevice() {
        return new java.io.File(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "NUL"
            : "/dev/null");
    }
}
