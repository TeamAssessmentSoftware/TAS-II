package sa.net;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.core.cot.CotEvent;
import sa.core.cot.CotFormatException;
import sa.core.cot.CotXml;
import sa.core.cot.TakProtocol;

/**
 * Point-to-point CoT over TCP, the way ATAK, WinTAK and TAKX reach each other without a TAK Server: each
 * client listens on port 4242 and puts ip:4242:tcp in its SA contact, and chat and alerts go straight to
 * those endpoints. Comms listens here and advertises the port in the beacon.
 */
public final class DirectLink implements AutoCloseable {

    public static final int FIRST_PORT = 4242;
    // TAKX on the same machine already holds 4242, so the next free port is taken instead
    private static final int PORTS = 10;
    private static final int CONNECT_MS = 3000;
    private static final int READ_MS = 60_000;
    private static final Logger LOG = LoggerFactory.getLogger(DirectLink.class);

    private final CotSink sink;
    // a few readers at a time; more connections than that are closed rather than queued
    private final ThreadPoolExecutor readers = new ThreadPoolExecutor(0, 16, 30, TimeUnit.SECONDS,
        new SynchronousQueue<>(), r -> {
            Thread t = new Thread(r, "sa-direct-read");
            t.setDaemon(true);
            return t;
        });
    private ServerSocket server;

    public DirectLink(CotSink sink) {
        this.sink = sink;
    }

    /** Starts listening on 4242 or the next free port; returns the port, or -1 when none could be opened. */
    public synchronized int start() {
        if (server != null) {
            return server.getLocalPort();
        }
        for (int port = FIRST_PORT; port < FIRST_PORT + PORTS && server == null; port++) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(port));
                server = s;
            } catch (IOException e) {
                LOG.debug("direct port {} busy: {}", port, e.getMessage());
            }
        }
        if (server == null) {
            LOG.warn("no direct TCP port free in {}..{}", FIRST_PORT, FIRST_PORT + PORTS - 1);
            return -1;
        }
        ServerSocket s = server;
        Thread t = new Thread(() -> accept(s), "sa-direct-accept");
        t.setDaemon(true);
        t.start();
        LOG.info("direct CoT on TCP {}", s.getLocalPort());
        return s.getLocalPort();
    }

    private void accept(ServerSocket s) {
        while (!s.isClosed()) {
            try {
                Socket c = s.accept();
                try {
                    readers.execute(() -> read(c));
                } catch (java.util.concurrent.RejectedExecutionException full) {
                    close(c);
                }
            } catch (IOException e) {
                if (!s.isClosed()) {
                    LOG.debug("direct accept failed: {}", e.getMessage());
                }
            }
        }
    }

    private void read(Socket c) {
        String source = "direct:" + c.getInetAddress().getHostAddress();
        try (c; InputStream in = c.getInputStream()) {
            c.setSoTimeout(READ_MS);
            StreamDecoder decoder = new StreamDecoder();
            byte[] buf = new byte[65536];
            boolean first = true;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (first && (buf[0] & 0xFF) == TakProtocol.MAGIC) {
                    decoder.protobufFromStart();
                }
                first = false;
                for (CotEvent e : decoder.feed(buf, 0, n)) {
                    sink.accept(e, source);
                }
            }
        } catch (IOException | CotFormatException e) {
            LOG.debug("direct link from {} ended: {}", source, e.getMessage());
        }
    }

    /** Sends one event to an endpoint such as 10.0.0.190:4242:tcp; false when it is not TCP or not reachable. */
    public static boolean send(String endpoint, CotEvent e) {
        String[] f = endpoint == null ? new String[0] : endpoint.split(":");
        if (f.length < 3 || !"tcp".equals(f[2]) || f[0].isBlank() || "*".equals(f[0])) {
            return false;
        }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(f[0], Integer.parseInt(f[1])), CONNECT_MS);
            s.getOutputStream().write(CotXml.write(e).getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            return true;
        } catch (IOException | IllegalArgumentException ex) {
            LOG.debug("direct send to {} failed: {}", endpoint, ex.getMessage());
            return false;
        }
    }

    /**
     * The LAN address other clients should use to reach us: a private IPv4 address on a running interface,
     * or on the interfaces named in sa.mesh.interfaces when that is set. Null when there is none.
     */
    public static String lanAddress() {
        String only = System.getProperty("sa.mesh.interfaces");
        String fallback = null;
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                boolean named = only != null && List.of(only.split(",")).contains(nic.getName());
                if (only != null ? !named : !nic.isUp() || nic.isLoopback() || nic.isVirtual()) {
                    continue;
                }
                for (InetAddress a : Collections.list(nic.getInetAddresses())) {
                    if (a instanceof Inet4Address) {
                        if (a.isSiteLocalAddress() || named) {
                            return a.getHostAddress();
                        }
                        fallback = fallback == null ? a.getHostAddress() : fallback;
                    }
                }
            }
        } catch (SocketException e) {
            LOG.debug("cannot list interfaces: {}", e.getMessage());
        }
        return fallback;
    }

    @Override
    public synchronized void close() {
        if (server != null) {
            close(server);
            server = null;
        }
        readers.shutdownNow();
    }

    private static void close(java.io.Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
            // closing a socket that is already gone has nothing left to report
        }
    }
}
