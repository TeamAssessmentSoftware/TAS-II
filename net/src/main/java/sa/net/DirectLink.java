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

/** Point-to-point CoT over TCP for clients without a TAK Server. */
public final class DirectLink implements AutoCloseable {

    public static final int FIRST_PORT = 4242;
    // Ports to try from 4242 when it is taken.
    private static final int PORTS = 10;
    private static final int CONNECT_MS = 3000;
    private static final int READ_MS = 60_000;
    private static final Logger LOG = LoggerFactory.getLogger(DirectLink.class);

    private final CotSink sink;
    // Small reader pool that refuses extra connections.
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

    /** Listens on 4242 or the next free port and returns it, or -1. */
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

    /** Sends one event to a TCP endpoint and returns false on failure. */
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

    /** Returns the private LAN address other clients can reach us on, or null. */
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
            // Nothing to report for a socket that is already gone.
        }
    }
}
