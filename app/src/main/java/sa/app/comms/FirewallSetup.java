package sa.app.comms;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.Settings;
import sa.app.SystemTools;

/** Opens the app's ports in the system firewall when no installer has. */
public final class FirewallSetup {

    /** Set after the first attempt so the user is asked only once. */
    static final String ASKED = "net.firewallAsked";
    private static final String RULE = "TAS II";
    private static final Logger LOG = LoggerFactory.getLogger(FirewallSetup.class);

    public enum Result { NOT_NEEDED, OPENED, DECLINED, UNSUPPORTED }

    private FirewallSetup() {
    }

    /** Opens the ports in the background on a packaged build's first start. */
    public static void onStart(Settings settings, Consumer<String> notify) {
        String app = System.getProperty("jpackage.app-path");
        if (app == null || settings.getBool(ASKED, false)) {
            return;
        }
        Thread t = new Thread(() -> {
            Result r = open(Path.of(app), false);
            settings.set(ASKED, "true");
            report(r, notify);
        }, "sa-firewall");
        t.setDaemon(true);
        t.start();
    }

    /** Opens the ports again on request, even if a rule exists. */
    public static void openNow(Consumer<String> notify) {
        Thread t = new Thread(() -> {
            String app = System.getProperty("jpackage.app-path");
            report(app == null ? Result.UNSUPPORTED : open(Path.of(app), true), notify);
        }, "sa-firewall");
        t.setDaemon(true);
        t.start();
    }

    private static void report(Result r, Consumer<String> notify) {
        String text = switch (r) {
            case OPENED -> "Firewall ports opened, so other TAK clients on the network can reach you";
            case DECLINED -> "Firewall ports were not opened; other TAK clients may not reach you. "
                + "TAK Server ▸ Open Firewall Ports tries again.";
            case UNSUPPORTED -> "This build cannot change the firewall itself; allow UDP 6969 and 17012 and "
                + "TCP 4242-4251 for TAS II.";
            case NOT_NEEDED -> null;
        };
        LOG.info("firewall setup: {}", r);
        if (text != null) {
            SwingUtilities.invokeLater(() -> notify.accept(text));
        }
    }

    static Result open(Path app, boolean force) {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                return windows(app, force);
            }
            if (os.contains("mac")) {
                return mac(app);
            }
            return linux(app, force);
        } catch (IOException e) {
            LOG.warn("firewall setup failed: {}", e.getMessage());
            return Result.UNSUPPORTED;
        }
    }

    private static Result linux(Path app, boolean force) throws IOException {
        boolean packaged = Files.exists(Path.of("/etc/ufw/applications.d/tas-ii"))
            || Files.exists(Path.of("/usr/lib/firewalld/services/tas-ii.xml"))
            || Files.exists(Path.of("/etc/firewalld/services/tas-ii.xml"));
        if (packaged && !force) {
            return Result.NOT_NEEDED;
        }
        boolean ufw = Files.isExecutable(Path.of("/usr/sbin/ufw")) && ufwEnabled();
        boolean firewalld = run(List.of("firewall-cmd", "--state"), 10) == 0;
        if (!ufw && !firewalld) {
            return Result.NOT_NEEDED;
        }
        // The helper script ships in the app's lib folder.
        Path lib = app.toAbsolutePath().getParent().getParent().resolve("lib");
        if (!Files.isRegularFile(lib.resolve("tas-ii-firewall")) || !onPath("pkexec")) {
            return Result.UNSUPPORTED;
        }
        // Root cannot read an AppImage mount, so pkexec runs a private copy.
        Path tmp = Files.createTempDirectory("tas-ii-firewall",
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        try {
            for (String f : List.of("tas-ii-firewall", "ufw-tas-ii", "firewalld-tas-ii.xml")) {
                Files.copy(lib.resolve(f), tmp.resolve(f), StandardCopyOption.REPLACE_EXISTING);
            }
            int rc = run(List.of("pkexec", "/bin/sh", tmp.resolve("tas-ii-firewall").toString(), "add"), 600);
            return rc == 0 ? Result.OPENED : Result.DECLINED;
        } finally {
            for (String f : List.of("tas-ii-firewall", "ufw-tas-ii", "firewalld-tas-ii.xml")) {
                Files.deleteIfExists(tmp.resolve(f));
            }
            Files.deleteIfExists(tmp);
        }
    }

    // Checks whether UFW is enabled.
    private static boolean ufwEnabled() {
        try {
            return Files.readAllLines(Path.of("/etc/ufw/ufw.conf")).stream()
                .map(String::trim).anyMatch(l -> l.equalsIgnoreCase("ENABLED=yes"));
        } catch (IOException e) {
            return false;
        }
    }

    // Adds both inbound rules in one elevated PowerShell call.
    private static Result windows(Path app, boolean force) {
        String exists = "if (Get-NetFirewallRule -DisplayName '" + RULE + "' -ErrorAction SilentlyContinue) "
            + "{ exit 0 } else { exit 1 }";
        if (!force && run(List.of(SystemTools.powershell(), "-NoProfile", "-NonInteractive", "-Command", exists), 60) == 0) {
            return Result.NOT_NEEDED;
        }
        String program = app.toAbsolutePath().toString().replace("'", "''");
        String add = "Remove-NetFirewallRule -DisplayName '" + RULE + "' -ErrorAction SilentlyContinue; "
            + "New-NetFirewallRule -DisplayName '" + RULE + "' -Direction Inbound -Action Allow -Protocol UDP "
            + "-LocalPort 6969,17012 -Program '" + program + "' | Out-Null; "
            + "New-NetFirewallRule -DisplayName '" + RULE + "' -Direction Inbound -Action Allow -Protocol TCP "
            + "-LocalPort 4242-4251 -Program '" + program + "' | Out-Null";
        String encoded = Base64.getEncoder().encodeToString(add.getBytes(StandardCharsets.UTF_16LE));
        String elevate = "try { $p = Start-Process -FilePath '" + SystemTools.powershell().replace("'", "''")
            + "' -Verb RunAs -Wait -PassThru -WindowStyle Hidden "
            + "-ArgumentList '-NoProfile','-EncodedCommand','" + encoded + "'; exit $p.ExitCode } catch { exit 1223 }";
        int rc = run(List.of(SystemTools.powershell(), "-NoProfile", "-Command", elevate), 600);
        return rc == 0 ? Result.OPENED : Result.DECLINED;
    }

    // Allows the app through the macOS firewall when it is on.
    private static Result mac(Path app) throws IOException {
        String fw = "/usr/libexec/ApplicationFirewall/socketfilterfw";
        Process p = new ProcessBuilder(fw, "--getglobalstate").redirectErrorStream(true).start();
        String state = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!state.contains("State = 1") && !state.contains("State = 2")) {
            return Result.NOT_NEEDED;
        }
        Path bundle = app.toAbsolutePath();
        for (Path q = bundle; q != null; q = q.getParent()) {
            if (q.getFileName() != null && q.getFileName().toString().endsWith(".app")) {
                bundle = q;
                break;
            }
        }
        String quoted = "'" + bundle.toString().replace("'", "'\\''") + "'";
        String shell = fw + " --add " + quoted + " && " + fw + " --unblockapp " + quoted;
        String script = "do shell script \"" + shell.replace("\\", "\\\\").replace("\"", "\\\"")
            + "\" with administrator privileges";
        int rc = run(List.of("/usr/bin/osascript", "-e", script), 600);
        return rc == 0 ? Result.OPENED : Result.DECLINED;
    }

    // Checks whether an executable with this name is on PATH.
    static boolean onPath(String name) {
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        for (String dir : path.split(File.pathSeparator)) {
            if (!dir.isEmpty() && Files.isExecutable(Path.of(dir, name))) {
                return true;
            }
        }
        return false;
    }

    // Runs a command quietly and returns its exit code, or -1 on failure.
    private static int run(List<String> cmd, int timeoutSeconds) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return -1;
            }
            return p.exitValue();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }
}
