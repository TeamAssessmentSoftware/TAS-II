package sa.app.gps;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Consumer;
import sa.core.gnss.GnssFix;

/** Windows location services, read through a PowerShell child process. */
final class WindowsLocationGps implements GpsSource {

    private static final String SCRIPT = String.join("\n",
        "Add-Type -AssemblyName System.Device",
        "$w = New-Object System.Device.Location.GeoCoordinateWatcher([System.Device.Location.GeoPositionAccuracy]::High)",
        "$w.MovementThreshold = 0",
        "$null = $w.TryStart($false, [TimeSpan]::FromSeconds(5))",
        "$c = [Globalization.CultureInfo]::InvariantCulture",
        "while ($true) {",
        "  $l = $w.Position.Location",
        "  if ($w.Permission -eq 'Denied') { 'denied' }",
        "  elseif ($l.IsUnknown) { 'status ' + $w.Status }",
        "  else { 'fix ' + (($l.Latitude, $l.Longitude, $l.Altitude, $l.HorizontalAccuracy, $l.Course, $l.Speed |"
            + " ForEach-Object { $_.ToString('R', $c) }) -join ' ') }",
        "  [Console]::Out.Flush()",
        "  Start-Sleep -Milliseconds 1000",
        "}");

    private volatile Process process;

    @Override
    public String describe() {
        return "Windows location";
    }

    // Windows PowerShell from the system folder, so a program of that name earlier in PATH is never run instead.
    private static String powershell() {
        String root = System.getenv("SystemRoot");
        return java.nio.file.Path.of(root == null || root.isBlank() ? "C:\\Windows" : root, "System32",
            "WindowsPowerShell", "v1.0", "powershell.exe").toString();
    }

    @Override
    public void run(Consumer<GnssFix> fixes, Consumer<String> status) throws IOException {
        String encoded = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
        Process p = new ProcessBuilder(powershell(), "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
            .redirectErrorStream(true).start();
        process = p;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.strip().split(" ");
                if (f[0].equals("denied")) {
                    throw new IOException("location is off for desktop apps; turn it on in Settings, Privacy & security,"
                        + " Location");
                } else if (f[0].equals("status")) {
                    status.accept("Windows location: " + (f.length > 1 && f[1].equals("Disabled")
                        ? "location services are turned off" : "waiting for a position"));
                } else if (f[0].equals("fix") && f.length == 7) {
                    fixes.accept(new GnssFix(Double.parseDouble(f[1]), Double.parseDouble(f[2]),
                        Double.parseDouble(f[3]), Double.NaN, Double.parseDouble(f[5]), Double.parseDouble(f[6]),
                        Double.parseDouble(f[4]), -1, "Windows location"));
                }
            }
        } finally {
            close();
        }
        throw new IOException("Windows location stopped");
    }

    @Override
    public void close() {
        Process p = process;
        process = null;
        if (p != null) {
            p.destroy();
        }
    }
}
