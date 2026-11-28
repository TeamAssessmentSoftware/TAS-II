package sa.net;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.core.cot.CotEvent;
import sa.core.cot.CotFormatException;
import sa.core.cot.TakProtocol;

/**
 * Mesh situational awareness: CoT over UDP multicast, as ATAK, iTAK and WinTAK use on a LAN.
 * Receives both plain XML and TAK Protocol v1; sends XML, which every TAK client decodes.
 */
public final class MeshTransport implements AutoCloseable {

    public static final InetSocketAddress SA_GROUP = new InetSocketAddress("239.2.3.1", 6969);
    // the older chat group some clients still use
    public static final InetSocketAddress CHAT_GROUP = new InetSocketAddress("224.10.10.1", 17012);

    private static final Logger LOG = LoggerFactory.getLogger(MeshTransport.class);
    private static final int MAX_PACKET = 65_507;

    public enum State { STOPPED, RUNNING, FAILED }

    private final String ownUid;
    private final CotSink sink;
    private final List<Receiver> receivers = new ArrayList<>();
    private final AtomicLong received = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private volatile State state = State.STOPPED;
    private volatile String failure = "";
    private MulticastSocket sender;

    public MeshTransport(String ownUid, CotSink sink) {
        this.ownUid = ownUid;
        this.sink = sink;
    }

    public synchronized void start() {
        if (state == State.RUNNING) {
            return;
        }
        try {
            sender = new MulticastSocket();
            sender.setTimeToLive(1);
            List<NetworkInterface> nics = usableInterfaces();
            for (InetSocketAddress group : List.of(SA_GROUP, CHAT_GROUP)) {
                Receiver r = new Receiver(group, nics);
                receivers.add(r);
                r.start();
            }
            state = State.RUNNING;
            LOG.info("mesh joined on {} interface(s)", nics.size());
        } catch (IOException e) {
            failure = e.getMessage();
            state = State.FAILED;
            LOG.warn("mesh failed to start", e);
            stop();
            state = State.FAILED;
        }
    }

    public synchronized void stop() {
        for (Receiver r : receivers) {
            r.close();
        }
        receivers.clear();
        if (sender != null) {
            sender.close();
            sender = null;
        }
        state = State.STOPPED;
    }

    public State state() {
        return state;
    }

    public String failure() {
        return failure;
    }

    public long receivedCount() {
        return received.get();
    }

    public long rejectedCount() {
        return rejected.get();
    }

    /** Sends on every usable interface: chat to the chat group, as ATAK does, everything else to the SA group. */
    public void send(CotEvent e) {
        MulticastSocket s;
        synchronized (this) {
            s = sender;
        }
        if (s == null) {
            return;
        }
        byte[] bytes = TakProtocol.encodeMesh(e, 0);
        InetSocketAddress group = e.type().startsWith("b-t-f") ? CHAT_GROUP : SA_GROUP;
        try {
            for (NetworkInterface nic : usableInterfaces()) {
                s.setNetworkInterface(nic);
                s.send(new DatagramPacket(bytes, bytes.length, group));
            }
        } catch (IOException ex) {
            LOG.debug("mesh send failed: {}", ex.getMessage());
        }
    }

    @Override
    public void close() {
        stop();
    }

    static List<NetworkInterface> usableInterfaces() throws SocketException {
        List<NetworkInterface> out = new ArrayList<>();
        // -Dsa.mesh.interfaces=eth0,wlan0 picks interfaces by name, as a radio or test setup may need
        String chosen = System.getProperty("sa.mesh.interfaces", "").trim();
        if (!chosen.isEmpty()) {
            for (String name : chosen.split(",")) {
                NetworkInterface nic = NetworkInterface.getByName(name.trim());
                if (nic != null && nic.isUp()) {
                    out.add(nic);
                }
            }
            return out;
        }
        for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (nic.isUp() && nic.supportsMulticast() && !nic.isLoopback() && !nic.isPointToPoint()
                && nic.getInetAddresses().hasMoreElements()) {
                out.add(nic);
            }
        }
        if (out.isEmpty()) {
            // a laptop with no network still sees itself over loopback
            NetworkInterface lo = NetworkInterface.getByInetAddress(InetAddress.getLoopbackAddress());
            if (lo != null) {
                out.add(lo);
            }
        }
        return out;
    }

    private final class Receiver extends Thread {
        private final InetSocketAddress group;
        private final MulticastSocket socket;
        private volatile boolean open = true;

        Receiver(InetSocketAddress group, List<NetworkInterface> nics) throws IOException {
            super("sa-mesh-" + group.getPort());
            setDaemon(true);
            this.group = group;
            socket = new MulticastSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(group.getPort()));
            socket.setSoTimeout(1000);
            int joined = 0;
            for (NetworkInterface nic : nics) {
                try {
                    socket.joinGroup(group, nic);
                    joined++;
                } catch (IOException e) {
                    LOG.debug("cannot join {} on {}: {}", group, nic.getName(), e.getMessage());
                }
            }
            if (joined == 0) {
                socket.close();
                throw new IOException("could not join " + group + " on any interface");
            }
        }

        @Override
        public void run() {
            byte[] buf = new byte[MAX_PACKET];
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            while (open) {
                try {
                    packet.setLength(buf.length);
                    socket.receive(packet);
                    CotEvent e = TakProtocol.decodeMesh(buf, packet.getLength());
                    if (e.uid().equals(ownUid)) {
                        continue;
                    }
                    received.incrementAndGet();
                    sink.accept(e, "mesh:" + packet.getAddress().getHostAddress());
                } catch (SocketTimeoutException timeout) {
                    // lets close() be noticed
                } catch (CotFormatException bad) {
                    rejected.incrementAndGet();
                    LOG.debug("mesh packet on {} rejected: {}", group, bad.getMessage());
                } catch (IOException ex) {
                    if (open) {
                        LOG.warn("mesh receive on {} failed: {}", group, ex.getMessage());
                    }
                    break;
                } catch (RuntimeException ex) {
                    // a bad listener must not kill the receiver
                    LOG.warn("mesh listener failed", ex);
                }
            }
        }

        void close() {
            open = false;
            socket.close();
        }
    }
}
