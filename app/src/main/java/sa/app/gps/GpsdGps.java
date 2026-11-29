package sa.app.gps;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import sa.core.gnss.GnssFix;

/** Positions from a gpsd daemon over its JSON protocol. */
final class GpsdGps implements GpsSource {

    private final String host;
    private final int port;
    private volatile Socket socket;

    GpsdGps(String address) {
        String a = address == null || address.isBlank() ? GpsService.DEFAULT_GPSD : address.strip();
        int colon = a.lastIndexOf(':');
        host = colon > 0 ? a.substring(0, colon) : a;
        port = colon > 0 ? Integer.parseInt(a.substring(colon + 1)) : 2947;
    }

    @Override
    public String describe() {
        return "gpsd at " + host + ":" + port;
    }

    @Override
    public void run(Consumer<GnssFix> fixes, Consumer<String> status) throws IOException {
        Socket s = new Socket();
        socket = s;
        try (s) {
            s.connect(new InetSocketAddress(host, port), 2_000);
            s.getOutputStream().write("?WATCH={\"enable\":true,\"json\":true};\n".getBytes(StandardCharsets.US_ASCII));
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            int satellites = -1;
            long noted = 0;
            String line;
            while ((line = r.readLine()) != null) {
                JsonObject o;
                try {
                    o = JsonParser.parseString(line).getAsJsonObject();
                } catch (RuntimeException e) {
                    continue;
                }
                switch (text(o, "class")) {
                    case "DEVICES" -> {
                        if (o.has("devices") && o.getAsJsonArray("devices").isEmpty()) {
                            status.accept(describe() + " has no receiver attached");
                        }
                    }
                    case "SKY" -> satellites = satellitesUsed(o, satellites);
                    case "TPV" -> {
                        GnssFix fix = fix(o, satellites);
                        if (fix != null) {
                            fixes.accept(fix);
                        } else if (System.currentTimeMillis() - noted > 2_000) {
                            noted = System.currentTimeMillis();
                            status.accept(describe() + ": waiting for a fix");
                        }
                    }
                    default -> {
                    }
                }
            }
        } finally {
            socket = null;
        }
        throw new IOException("gpsd closed the connection");
    }

    /** The fix in a TPV report, or null when it has none. */
    static GnssFix fix(JsonObject tpv, int satellites) {
        int mode = tpv.has("mode") ? tpv.get("mode").getAsInt() : 0;
        if (mode < 2 || !tpv.has("lat") || !tpv.has("lon")) {
            return null;
        }
        double msl = number(tpv, "altMSL");
        if (Double.isNaN(msl)) {
            msl = number(tpv, "alt");
        }
        double accuracy = number(tpv, "eph");
        if (Double.isNaN(accuracy)) {
            accuracy = Math.hypot(number(tpv, "epx"), number(tpv, "epy"));
        }
        return new GnssFix(number(tpv, "lat"), number(tpv, "lon"), msl, number(tpv, "altHAE"), number(tpv, "track"),
            number(tpv, "speed"), accuracy, satellites, mode == 3 ? "3D" : "2D");
    }

    private static int satellitesUsed(JsonObject sky, int previous) {
        if (sky.has("uSat")) {
            return sky.get("uSat").getAsInt();
        }
        if (!sky.has("satellites")) {
            return previous;
        }
        int used = 0;
        for (JsonElement e : sky.getAsJsonArray("satellites")) {
            JsonObject sat = e.getAsJsonObject();
            if (sat.has("used") && sat.get("used").getAsBoolean()) {
                used++;
            }
        }
        return used;
    }

    private static double number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? Double.NaN : e.getAsDouble();
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    @Override
    public void close() {
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                // Closing only ends the run.
            }
        }
    }
}
