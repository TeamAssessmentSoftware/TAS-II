package sa.app.update;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class UpdaterTest {

    @TempDir
    Path tmp;

    @Test
    void comparesDottedVersions() {
        assertThat(Updater.newer("0.1.3", "0.1.2")).isTrue();
        assertThat(Updater.newer("v0.2.0", "0.1.12")).isTrue();
        assertThat(Updater.newer("0.1.10", "0.1.9")).isTrue();
        assertThat(Updater.newer("0.1.2", "0.1.2")).isFalse();
        assertThat(Updater.newer("0.1.2", "0.1.3")).isFalse();
        assertThat(Updater.newer("1.0", "0.9.9")).isTrue();
        assertThat(Updater.newer("0.1.2", "dev")).isFalse();
    }

    @Test
    void readsTheTagFromTheLatestRelease() {
        assertThat(Updater.parse("{\"tag_name\":\"v0.1.3\",\"draft\":false}"))
            .contains(new Updater.Release("0.1.3", "v0.1.3"));
        assertThat(Updater.parse("{\"tag_name\":\"nightly\"}")).isEmpty();
        assertThat(Updater.parse("{\"message\":\"Not Found\"}")).isEmpty();
        assertThat(Updater.parse("not json")).isEmpty();
        assertThat(new Updater.Release("0.1.3", "v0.1.3").base())
            .isEqualTo("https://github.com/TeamAssessmentSoftware/TAS-II/releases/download/v0.1.3");
    }

    @Test
    void tellsHowThisCopyWasInstalled() {
        assertThat(Updater.kind("Linux", "/opt/tas-ii/bin/tas-ii", null, null)).isEqualTo(Updater.Kind.LINUX_SYSTEM);
        assertThat(Updater.kind("Linux", null, "/home/u/TAS_II.AppImage", null)).isEqualTo(Updater.Kind.APPIMAGE);
        assertThat(Updater.kind("Linux", null, null, null)).isEqualTo(Updater.Kind.NONE);
        assertThat(Updater.kind("Linux", "/home/u/build/tas-ii", null, null)).isEqualTo(Updater.Kind.NONE);
        assertThat(Updater.kind("Windows 11", "C:\\Users\\u\\AppData\\Local\\Programs\\TAS II\\tas-ii\\tas-ii.exe", null,
            "C:\\Users\\u\\AppData\\Local")).isEqualTo(Updater.Kind.WINDOWS);
        assertThat(Updater.kind("Windows 11", "D:\\tas-ii\\tas-ii.exe", null, "C:\\Users\\u\\AppData\\Local"))
            .isEqualTo(Updater.Kind.NONE);
        assertThat(Updater.kind("Mac OS X", "/Applications/TAS II.app/Contents/MacOS/TAS II", null, null))
            .isEqualTo(Updater.Kind.MAC);
    }

    @Test
    void buildsTheWindowsCommandWithQuotedValues() {
        List<String> cmd = Updater.command(Updater.Kind.WINDOWS, new Updater.Release("0.1.3", "v0.1.3"), 42,
            "C:\\Users\\o'brien\\AppData\\Local\\Programs\\TAS II\\tas-ii\\tas-ii.exe", null);
        assertThat(cmd).startsWith("powershell.exe");
        assertThat(cmd.get(cmd.size() - 1)).contains("$p = 42;").contains("'C:\\Users\\o''brien\\")
            .contains("/releases/download/v0.1.3'").contains("install.ps1 does not match SHA256SUMS");
        assertThat(Updater.command(Updater.Kind.NONE, new Updater.Release("0.1.3", "v0.1.3"), 1, "x", null)).isEmpty();
    }

    @Test
    void retriesAVersionOnlyAfterADay() {
        Path state = tmp.resolve("state/update-attempt");
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        assertThat(Updater.triedRecently(state, "0.1.3", now)).isFalse();
        Updater.markTried(state, "0.1.3", now);
        assertThat(Updater.triedRecently(state, "0.1.3", now.plus(Duration.ofHours(23)))).isTrue();
        assertThat(Updater.triedRecently(state, "0.1.4", now)).isFalse();
        assertThat(Updater.triedRecently(state, "0.1.3", now.plus(Duration.ofHours(25)))).isFalse();
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void appImageUpdateReplacesTheFileAndStartsIt() throws Exception {
        Path marker = tmp.resolve("started");
        byte[] fresh = ("#!/bin/sh\necho new > '" + marker + "'\n").getBytes(StandardCharsets.UTF_8);
        String name = "TAS_II-0.1.3-" + ("aarch64".equals(System.getProperty("os.arch")) ? "aarch64" : "x86_64") + ".AppImage";
        HttpServer server = release(Map.of(name, fresh));
        try {
            Path app = tmp.resolve("TAS_II.AppImage");
            Files.writeString(app, "#!/bin/sh\necho old > '" + marker + "'\n");
            run(List.of("sh", "-c", Scripts.POSIX, "t", "APPIMAGE", "999999999", base(server), "0.1.3",
                app.toString()), Map.of());
            assertThat(Files.readAllBytes(app)).isEqualTo(fresh);
            awaitFile(marker);
            assertThat(Files.readString(marker).trim()).isEqualTo("new");
        } finally {
            server.stop(0);
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void systemUpdateRunsTheCheckedInstallScriptThroughPkexec() throws Exception {
        Path log = tmp.resolve("installed");
        byte[] install = ("#!/bin/sh\necho \"$TAS_II_BASE_URL $1\" > '" + log + "'\n").getBytes(StandardCharsets.UTF_8);
        HttpServer server = release(Map.of("install.sh", install));
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        Path pkexec = bin.resolve("pkexec");
        Files.writeString(pkexec, "#!/bin/sh\nexec \"$@\"\n");
        Files.setPosixFilePermissions(pkexec, PosixFilePermissions.fromString("rwxr-xr-x"));
        Path app = tmp.resolve("tas-ii");
        Files.writeString(app, "#!/bin/sh\ntrue\n");
        Files.setPosixFilePermissions(app, PosixFilePermissions.fromString("rwxr-xr-x"));
        try {
            run(List.of("sh", "-c", Scripts.POSIX, "t", "LINUX_SYSTEM", "999999999", base(server), "0.1.3",
                app.toString()), Map.of("PATH", bin + ":" + System.getenv("PATH")));
            assertThat(Files.readString(log).trim()).isEqualTo(base(server) + " install");
        } finally {
            server.stop(0);
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void refusesAnInstallScriptThatDoesNotMatchTheChecksums() throws Exception {
        Path log = tmp.resolve("installed");
        HttpServer server = release(Map.of("install.sh", ("#!/bin/sh\ntouch '" + log + "'\n")
            .getBytes(StandardCharsets.UTF_8)), "install.sh", "0".repeat(64));
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        Path pkexec = bin.resolve("pkexec");
        Files.writeString(pkexec, "#!/bin/sh\nexec \"$@\"\n");
        Files.setPosixFilePermissions(pkexec, PosixFilePermissions.fromString("rwxr-xr-x"));
        try {
            run(List.of("sh", "-c", Scripts.POSIX, "t", "LINUX_SYSTEM", "999999999", base(server), "0.1.3", "true"),
                Map.of("PATH", bin + ":" + System.getenv("PATH")));
            assertThat(log).doesNotExist();
        } finally {
            server.stop(0);
        }
    }

    private static String base(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v0.1.3";
    }

    private static HttpServer release(Map<String, byte[]> files) throws Exception {
        return release(files, null, null);
    }

    // Serves the files and a SHA256SUMS for them, with one checksum optionally replaced.
    private static HttpServer release(Map<String, byte[]> files, String badName, String badSum) throws Exception {
        StringBuilder sums = new StringBuilder();
        for (var e : files.entrySet()) {
            String sum = e.getKey().equals(badName) ? badSum
                : HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(e.getValue()));
            sums.append(sum).append("  ").append(e.getKey()).append('\n');
        }
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v0.1.3/", ex -> {
            String name = ex.getRequestURI().getPath().substring("/v0.1.3/".length());
            byte[] body = name.equals("SHA256SUMS") ? sums.toString().getBytes(StandardCharsets.UTF_8)
                : files.get(name);
            if (body == null) {
                ex.sendResponseHeaders(404, -1);
            } else {
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
            }
            ex.close();
        });
        server.start();
        return server;
    }

    private static void run(List<String> cmd, Map<String, String> env) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
        pb.environment().putAll(env);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as(out).isTrue();
    }

    private static void awaitFile(Path f) throws InterruptedException {
        for (int i = 0; i < 50 && !Files.exists(f); i++) {
            Thread.sleep(100);
        }
    }
}
