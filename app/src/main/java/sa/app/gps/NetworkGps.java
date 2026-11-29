package sa.app.gps;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import sa.core.gnss.GnssFix;

/** NMEA sentences from a TCP server or in UDP datagrams, as network receivers and phone GPS apps send them. */
final class NetworkGps implements GpsSource {

    private final boolean udp;
    private final String host;
    private final int port;
    private volatile Closeable open;

    private NetworkGps(boolean udp, String host, int port) {
        this.udp = udp;
        this.host = host;
        this.port = port;
    }

    /** Reads from a TCP server given as host:port. */
    static NetworkGps tcp(String address) {
        String a = address == null ? "" : address.strip();
        int colon = a.lastIndexOf(':');
        if (colon <= 0) {
            return new NetworkGps(false, a, 0);
        }
        return new NetworkGps(false, a.substring(0, colon), Integer.parseInt(a.substring(colon + 1)));
    }

    /** Listens for datagrams on a UDP port. */
    static NetworkGps udp(int port) {
        return new NetworkGps(true, null, port);
    }

    @Override
    public String describe() {
        return udp ? "UDP port " + port : "TCP " + host + ":" + port;
    }

    @Override
    public void run(Consumer<GnssFix> fixes, Consumer<String> status) throws IOException {
        if (port <= 0 || port > 65_535) {
            throw new IOException("set the address as host:port in GPS Preferences");
        }
        if (udp) {
            listen(fixes, status);
            return;
        }
        Socket s = new Socket();
        open = s;
        try (s) {
            s.connect(new InetSocketAddress(host, port), 3_000);
            status.accept("Reading " + describe());
            GpsSource.readNmea(s.getInputStream(), describe(), fixes, status);
        } finally {
            open = null;
        }
        throw new IOException("the server closed the connection");
    }

    private void listen(Consumer<GnssFix> fixes, Consumer<String> status) throws IOException {
        try (DatagramSocket socket = new DatagramSocket(port)) {
            open = socket;
            status.accept("Listening on " + describe());
            GpsSource.Feed feed = new GpsSource.Feed(describe(), fixes, status);
            byte[] buf = new byte[4_096];
            while (!socket.isClosed()) {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                socket.receive(packet);
                String text = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII);
                for (String line : text.split("[\r\n]+")) {
                    feed.line(line);
                }
            }
        } finally {
            open = null;
        }
    }

    @Override
    public void close() {
        Closeable c = open;
        if (c != null) {
            try {
                c.close();
            } catch (IOException e) {
                // Closing only ends the run.
            }
        }
    }
}
