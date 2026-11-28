package sa.app.comms;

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

/**
 * Opens TAS II's ports (UDP 6969 and 17012 for the mesh, TCP 4242-4251 for direct CoT) in the system
 * firewall when no installer has: the AppImage and tar.gz on Linux, and Windows and macOS builds. It runs
 * on the first start of a packaged build, only when a firewall is on, through the system's own administrator
 * prompt (pkexec, UAC, the macOS password dialog), and asks once; the TAK Server pane can run it again.
 * The deb, rpm and pacman packages set the same rules at install time, so they are left alone.
 */
public final class FirewallSetup {

    /** Set once the first-start attempt has run, whatever came of it, so the user is asked only once. */
    static final String ASKED = "net.firewallAsked";
    private static final String RULE = "TAS II";
    private static final Logger LOG = LoggerFactory.getLogger(FirewallSetup.class);

    public enum Result { NOT_NEEDED, OPENED, DECLINED, UNSUPPORTED }

    private FirewallSetup() {
    }

    /** On a packaged build's first start, opens the ports in the background and reports the outcome. */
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

    /** The TAK Server pane's Open Firewall Ports button: asks again even if a rule seems to be there. */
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
        boolean firewalld = run(List.of("systemctl", "is-active", "--quiet", "firewalld"), 10) == 0;
        if (!ufw && !firewalld) {
            return Result.NOT_NEEDED;
        }
        // the helper and its rule files sit in the app's lib folder (bin/../lib)
        Path lib = app.toAbsolutePath().getParent().getParent().resolve("lib");
        if (!Files.isRegularFile(lib.resolve("tas-ii-firewall")) || run(List.of("which", "pkexec"), 10) != 0) {
            return Result.UNSUPPORTED;
        }
        // pkexec runs as root, which cannot read an AppImage's FUSE mount, so it runs a private copy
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

    // /etc/ufw/ufw.conf is readable by everyone and says whether UFW starts at boot
    private static boolean ufwEnabled() {
        try {
            return Files.readAllLines(Path.of("/etc/ufw/ufw.conf")).stream()
                .map(String::trim).anyMatch(l -> l.equalsIgnoreCase("ENABLED=yes"));
        } catch (IOException e) {
            return false;
        }
    }

    // two inbound rules named TAS II for this program, added in one elevated PowerShell; -EncodedCommand
    // keeps a path with spaces or quotes intact
    private static Result windows(Path app, boolean force) {
        String exists = "if (Get-NetFirewallRule -DisplayName '" + RULE + "' -ErrorAction SilentlyContinue) "
            + "{ exit 0 } else { exit 1 }";
        if (!force && run(List.of("powershell", "-NoProfile", "-NonInteractive", "-Command", exists), 60) == 0) {
            return Result.NOT_NEEDED;
        }
        String program = app.toAbsolutePath().toString().replace("'", "''");
        String add = "Remove-NetFirewallRule -DisplayName '" + RULE + "' -ErrorAction SilentlyContinue; "
            + "New-NetFirewallRule -DisplayName '" + RULE + "' -Direction Inbound -Action Allow -Protocol UDP "
            + "-LocalPort 6969,17012 -Program '" + program + "' | Out-Null; "
            + "New-NetFirewallRule -DisplayName '" + RULE + "' -Direction Inbound -Action Allow -Protocol TCP "
            + "-LocalPort 4242-4251 -Program '" + program + "' | Out-Null";
        String encoded = Base64.getEncoder().encodeToString(add.getBytes(StandardCharsets.UTF_16LE));
        String elevate = "try { $p = Start-Process powershell -Verb RunAs -Wait -PassThru -WindowStyle Hidden "
            + "-ArgumentList '-NoProfile','-EncodedCommand','" + encoded + "'; exit $p.ExitCode } catch { exit 1223 }";
        int rc = run(List.of("powershell", "-NoProfile", "-Command", elevate), 600);
        return rc == 0 ? Result.OPENED : Result.DECLINED;
    }

    // the macOS application firewall is off by default; when it is on, TAS II's bundle is added and allowed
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
        int rc = run(List.of("osascript", "-e", script), 600);
        return rc == 0 ? Result.OPENED : Result.DECLINED;
    }

    // runs a command with its output discarded; -1 when it could not start or did not finish in time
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
