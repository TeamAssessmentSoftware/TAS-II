package sa.net;

import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.core.cot.CotEvent;
import sa.core.cot.CotFormatException;
import sa.core.cot.TakProtocol;

/** Extra CoT inputs and outputs the user adds, such as a UDP port to listen on or a host to copy reports to. */
public final class CotPorts implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(CotPorts.class);
    private static final int MAX_PACKET = 65_507;

    /** Whether a port receives or sends. */
    public enum Direction { INPUT, OUTPUT }

    /** The transport a port uses. */
    public enum Protocol { UDP, TCP }

    /** One input or output, with an empty host meaning every local address for an input. */
    public record Port(Direction direction, Protocol protocol, String host, int port, boolean enabled) {

        public Port {
            host = host == null ? "" : host.strip();
            if (port < 1 || port > 65_535) {
                throw new IllegalArgumentException("port must be 1 to 65535");
            }
            if (direction == Direction.OUTPUT && host.isEmpty()) {
                throw new IllegalArgumentException("an output needs a host");
            }
            if (direction == Direction.INPUT && protocol == Protocol.TCP) {
                throw new IllegalArgumentException("TCP inputs use the direct TCP port");
            }
        }

        /** Reads a port written by {@link #toString()}. */
        public static Port parse(String text) {
            String[] f = text.strip().split(",", -1);
            if (f.length != 5) {
                throw new IllegalArgumentException("not a saved port: " + text);
            }
            return new Port(Direction.valueOf(f[0]), Protocol.valueOf(f[1]), f[2], Integer.parseInt(f[3]),
                Boolean.parseBoolean(f[4]));
        }

        @Override
        public String toString() {
            return String.join(",", direction.name(), protocol.name(), host, Integer.toString(port),
                Boolean.toString(enabled));
        }

        /** A short description such as "UDP in :4349" or "TCP out 10.0.0.5:8087". */
        public String label() {
            return protocol + (direction == Direction.INPUT ? " in " : " out ") + host + ":" + port;
        }
    }

    private final String ownUid;
    private final CotSink sink;
    private final List<Listener> inputs = new ArrayList<>();
    private final List<Port> outputs = new ArrayList<>();
    private final List<String> problems = new ArrayList<>();
    // Sends on its own thread so a slow host never holds up the caller.
    private final java.util.concurrent.ExecutorService sender = java.util.concurrent.Executors.newSingleThreadExecutor(
        r -> Thread.ofPlatform().daemon().name("cot-out").unstarted(r));

    public CotPorts(String ownUid, CotSink sink) {
        this.ownUid = ownUid;
        this.sink = sink;
    }

    /** Closes the open ports and opens the enabled ones in the list. */
    public synchronized void apply(List<Port> ports) {
        inputs.forEach(Listener::close);
        inputs.clear();
        outputs.clear();
        problems.clear();
        for (Port p : ports) {
            if (!p.enabled()) {
                continue;
            }
            if (p.direction() == Direction.OUTPUT) {
                outputs.add(p);
                continue;
            }
            try {
                Listener l = new Listener(p);
                inputs.add(l);
                Thread.ofPlatform().daemon().name("cot-in-" + p.port()).start(l);
            } catch (IOException e) {
                problems.add(p.label() + ": " + e.getMessage());
                LOG.warn("cannot open {}: {}", p.label(), e.getMessage());
            }
        }
    }

    /** Problems from the last apply, one line per port that did not open. */
    public synchronized List<String> problems() {
        return List.copyOf(problems);
    }

    /** Sends an event to every enabled output. */
    public void send(CotEvent e) {
        List<Port> targets;
        synchronized (this) {
            targets = List.copyOf(outputs);
        }
        if (targets.isEmpty()) {
            return;
        }
        byte[] bytes = TakProtocol.encodeMesh(e, 0);
        try {
            sender.execute(() -> deliver(targets, bytes));
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            // Closing.
        }
    }

    private static void deliver(List<Port> targets, byte[] bytes) {
        for (Port p : targets) {
            try {
                if (p.protocol() == Protocol.UDP) {
                    try (DatagramSocket s = new DatagramSocket()) {
                        s.send(new DatagramPacket(bytes, bytes.length, new InetSocketAddress(p.host(), p.port())));
                    }
                } else {
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress(p.host(), p.port()), 3000);
                        OutputStream out = s.getOutputStream();
                        out.write(bytes);
                        out.flush();
                    }
                }
            } catch (IOException | IllegalArgumentException ex) {
                LOG.debug("output {} failed: {}", p.label(), ex.getMessage());
            }
        }
    }

    @Override
    public synchronized void close() {
        sender.shutdownNow();
        inputs.forEach(Listener::close);
        inputs.clear();
        outputs.clear();
    }

    // Receives CoT packets on one UDP port, joining the group when the host is a multicast address.
    private final class Listener implements Runnable {

        private final Port port;
        private final DatagramSocket socket;
        private volatile boolean open = true;

        Listener(Port port) throws IOException {
            this.port = port;
            InetAddress group = port.host().isEmpty() ? null : InetAddress.getByName(port.host());
            if (group != null && group.isMulticastAddress()) {
                MulticastSocket m = new MulticastSocket(port.port());
                int joined = 0;
                for (NetworkInterface nic : MeshTransport.usableInterfaces()) {
                    try {
                        m.joinGroup(new InetSocketAddress(group, port.port()), nic);
                        joined++;
                    } catch (IOException ignored) {
                        // That interface cannot join.
                    }
                }
                if (joined == 0) {
                    m.close();
                    throw new IOException("could not join " + group.getHostAddress());
                }
                socket = m;
            } else {
                socket = group == null ? new DatagramSocket(port.port())
                    : new DatagramSocket(new InetSocketAddress(group, port.port()));
            }
            socket.setSoTimeout(1000);
        }

        @Override
        public void run() {
            byte[] buf = new byte[MAX_PACKET];
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            String source = port.protocol().name().toLowerCase(Locale.ROOT) + ":" + port.port();
            while (open) {
                try {
                    packet.setLength(buf.length);
                    socket.receive(packet);
                    CotEvent e = TakProtocol.decodeMesh(buf, packet.getLength());
                    if (!e.uid().equals(ownUid)) {
                        sink.accept(e, source);
                    }
                } catch (SocketTimeoutException timeout) {
                    // Lets close() be noticed.
                } catch (CotFormatException bad) {
                    LOG.debug("{} packet rejected: {}", port.label(), bad.getMessage());
                } catch (IOException ex) {
                    if (open) {
                        LOG.warn("{} receive failed: {}", port.label(), ex.getMessage());
                    }
                    break;
                } catch (RuntimeException ex) {
                    LOG.warn("{} listener failed", port.label(), ex);
                }
            }
        }

        void close() {
            open = false;
            socket.close();
        }
    }
}
