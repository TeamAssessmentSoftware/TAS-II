package sa.app.gps;

import com.fazecast.jSerialComm.SerialPort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import sa.core.gnss.GnssFix;
import sa.core.gnss.Nmea;

/** A GPS receiver on a serial or USB port. */
final class SerialGps implements GpsSource {

    /** Speeds tried in turn when the receiver's speed is not set, most common first. */
    static final int[] SPEEDS = {9600, 4800, 38400, 115200, 19200, 57600};
    // USB vendors of u-blox, Garmin and the Prolific bridge in common GPS pucks.
    private static final List<Integer> GNSS_VENDORS = List.of(0x1546, 0x091E, 0x067B);
    private static final Pattern GNSS_NAME = Pattern.compile("(?i)gps|gnss|u-?blox|garmin|sirf|nmea");
    private static final boolean WINDOWS = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");

    private final String port;
    private final int baud;
    private volatile SerialPort open;
    private volatile int speed;

    SerialGps(String port, int baud) {
        this.port = port;
        this.baud = baud;
    }

    @Override
    public String describe() {
        return port + (speed > 0 ? " at " + speed + " baud" : "");
    }

    @Override
    public void run(Consumer<GnssFix> fixes, Consumer<String> status) throws IOException {
        if (port.isBlank()) {
            throw new IOException("choose the receiver's port in GPS Preferences");
        }
        SerialPort p = SerialPort.getCommPort(port);
        p.setComPortParameters(baud > 0 ? baud : SPEEDS[0], 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY);
        p.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
        if (!p.openPort()) {
            throw new IOException(openFailure());
        }
        open = p;
        try {
            speed = baud > 0 ? baud : sweep(p, status);
            if (speed == 0) {
                throw new IOException("no NMEA sentences at any common speed");
            }
            status.accept("Reading " + describe());
            GpsSource.Feed feed = new GpsSource.Feed(describe(), fixes, status);
            readLines(p, Long.MAX_VALUE, line -> {
                feed.line(line);
                return false;
            });
            if (open != null) {
                throw new IOException("the receiver was disconnected");
            }
        } finally {
            close();
        }
    }

    // Finds the speed at which the port delivers valid sentences, or 0.
    private int sweep(SerialPort p, Consumer<String> status) {
        for (int s : SPEEDS) {
            if (open == null) {
                return 0;
            }
            status.accept("Trying " + port + " at " + s + " baud");
            p.setBaudRate(s);
            p.flushIOBuffers();
            if (readLines(p, 2_500, line -> Nmea.parse(line).isPresent())) {
                return s;
            }
        }
        return 0;
    }

    // Hands each line read within the time limit to the handler until it returns true, the port fails or closes.
    private boolean readLines(SerialPort p, long millis, java.util.function.Predicate<String> handler) {
        p.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 500, 0);
        byte[] buf = new byte[1_024];
        StringBuilder text = new StringBuilder();
        long end = millis == Long.MAX_VALUE ? Long.MAX_VALUE : System.currentTimeMillis() + millis;
        while (open != null && System.currentTimeMillis() < end) {
            int n = p.readBytes(buf, buf.length);
            if (n < 0) {
                return false;
            }
            for (int i = 0; i < n; i++) {
                char c = (char) (buf[i] & 0xFF);
                if (c == '\n' || c == '\r') {
                    if (!text.isEmpty() && handler.test(text.toString())) {
                        return true;
                    }
                    text.setLength(0);
                } else if (text.length() < 200) {
                    text.append(c);
                }
            }
        }
        return false;
    }

    private String openFailure() {
        Path device = Path.of(port);
        if (!WINDOWS && Files.exists(device) && !Files.isReadable(device)) {
            return "no permission to open " + port + "; add your user to the dialout group with"
                + " sudo usermod -aG dialout $USER, then sign out and back in";
        }
        return port + " could not be opened; it may be in use by another program";
    }

    @Override
    public void close() {
        SerialPort p = open;
        open = null;
        if (p != null) {
            p.closePort();
        }
    }

    /** Ports on this computer, each as its name and description. */
    static List<String[]> ports() {
        List<String[]> out = new ArrayList<>();
        for (SerialPort p : SerialPort.getCommPorts()) {
            out.add(new String[] {name(p), p.getPortDescription()});
        }
        return out;
    }

    /** Ports that look like GNSS receivers, for the automatic search. */
    static List<String> receivers() {
        List<String> out = new ArrayList<>();
        for (SerialPort p : SerialPort.getCommPorts()) {
            String text = p.getPortDescription() + " " + p.getDescriptivePortName();
            if (GNSS_VENDORS.contains(p.getVendorID()) || GNSS_NAME.matcher(text).find()) {
                out.add(name(p));
            }
        }
        return out;
    }

    private static String name(SerialPort p) {
        String path = p.getSystemPortPath();
        return WINDOWS || path == null || path.isBlank() ? p.getSystemPortName() : path;
    }
}
