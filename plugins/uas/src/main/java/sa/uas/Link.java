package sa.uas;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.util.function.Consumer;

/** One MAVLink connection that reads frames on its own thread and answers with a ground station heartbeat. */
abstract class Link implements AutoCloseable {

    // Our system id as a ground station, the value ground stations conventionally use.
    static final int GCS_SYSTEM = 255;
    private static final int GCS_COMPONENT = 190;

    final String label;
    private final Consumer<Mavlink.Frame> frames;
    private final Consumer<String> status;
    private final Mavlink.Reader reader = new Mavlink.Reader();
    private volatile boolean open = true;
    private volatile long lastBeat;
    private int sequence;
    private Thread thread;

    Link(String label, Consumer<Mavlink.Frame> frames, Consumer<String> status) {
        this.label = label;
        this.frames = frames;
        this.status = status;
    }

    final void start() {
        thread = Thread.ofVirtual().name("uas-" + label).start(() -> {
            try {
                run();
                status.accept(label + ": closed");
            } catch (IOException e) {
                if (open) {
                    status.accept(label + ": " + e.getMessage());
                }
            }
        });
    }

    boolean isOpen() {
        return open;
    }

    abstract void run() throws IOException;

    abstract void send(byte[] data) throws IOException;

    // Hands bytes to the frame reader, then sends our heartbeat about once a second while frames arrive.
    final void received(byte[] data, int length) {
        boolean[] any = {false};
        reader.feed(data, length, f -> {
            any[0] = true;
            frames.accept(f);
        });
        long now = System.currentTimeMillis();
        if (any[0] && now - lastBeat > 1000) {
            lastBeat = now;
            try {
                send(Mavlink.groundStationHeartbeat(sequence++, GCS_SYSTEM, GCS_COMPONENT));
            } catch (IOException e) {
                // A vehicle that cannot be answered still shows on the map.
            }
        }
    }

    @Override
    public void close() {
        open = false;
        closeQuietly();
        if (thread != null) {
            thread.interrupt();
        }
    }

    abstract void closeQuietly();

    /** Listens for MAVLink on a UDP port, the way ground stations and telemetry bridges send it. */
    static final class Udp extends Link {
        private final DatagramSocket socket;
        private volatile SocketAddress peer;

        Udp(int port, Consumer<Mavlink.Frame> frames, Consumer<String> status) throws IOException {
            super("UDP " + port, frames, status);
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(port));
            socket.setSoTimeout(1000);
        }

        @Override
        void run() throws IOException {
            byte[] buf = new byte[65_535];
            while (isOpen()) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(p);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                peer = p.getSocketAddress();
                received(p.getData(), p.getLength());
            }
        }

        @Override
        void send(byte[] data) throws IOException {
            SocketAddress to = peer;
            if (to != null) {
                socket.send(new DatagramPacket(data, data.length, to));
            }
        }

        @Override
        void closeQuietly() {
            socket.close();
        }
    }

    /** Connects to a TCP MAVLink server, such as a simulator or a MAVLink router. */
    static final class Tcp extends Link {
        private final String host;
        private final int port;
        private volatile Socket socket;

        Tcp(String host, int port, Consumer<Mavlink.Frame> frames, Consumer<String> status) {
            super("TCP " + host + ":" + port, frames, status);
            this.host = host;
            this.port = port;
        }

        @Override
        void run() throws IOException {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 5000);
            InputStream in = socket.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            while (isOpen() && (n = in.read(buf)) >= 0) {
                received(buf, n);
            }
        }

        @Override
        void send(byte[] data) throws IOException {
            Socket s = socket;
            if (s != null && s.isConnected()) {
                OutputStream out = s.getOutputStream();
                out.write(data);
                out.flush();
            }
        }

        @Override
        void closeQuietly() {
            try {
                Socket s = socket;
                if (s != null) {
                    s.close();
                }
            } catch (IOException e) {
                // Closing anyway.
            }
        }
    }

    /** Reads a telemetry radio or flight controller on a USB serial port. */
    static final class Serial extends Link {
        private final com.fazecast.jSerialComm.SerialPort port;

        Serial(String name, int baud, Consumer<Mavlink.Frame> frames, Consumer<String> status) throws IOException {
            super(name + " at " + baud, frames, status);
            port = com.fazecast.jSerialComm.SerialPort.getCommPort(name);
            port.setBaudRate(baud);
            port.setComPortTimeouts(com.fazecast.jSerialComm.SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 1000, 0);
            if (!port.openPort()) {
                throw new IOException("could not open " + name);
            }
        }

        @Override
        void run() throws IOException {
            byte[] buf = new byte[4096];
            while (isOpen() && port.isOpen()) {
                int n = port.readBytes(buf, buf.length);
                if (n < 0) {
                    throw new IOException("the serial port closed");
                }
                if (n > 0) {
                    received(buf, n);
                }
            }
        }

        @Override
        void send(byte[] data) {
            port.writeBytes(data, data.length);
        }

        @Override
        void closeQuietly() {
            port.closePort();
        }

        /** Names of the serial ports on this computer. */
        static String[] ports() {
            return java.util.Arrays.stream(com.fazecast.jSerialComm.SerialPort.getCommPorts())
                .map(com.fazecast.jSerialComm.SerialPort::getSystemPortPath).toArray(String[]::new);
        }
    }
}
