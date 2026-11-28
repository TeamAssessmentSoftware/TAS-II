package sa.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.core.cot.CotEvent;
import sa.core.cot.CotFormatException;
import sa.core.cot.CotXml;
import sa.core.cot.TakProtocol;
import sa.core.cot.XmlElement;

/**
 * A streaming connection to a TAK Server over TCP or TLS. Starts in XML, moves to TAK Protocol v1
 * when the server offers it, and reconnects with backoff until stopped.
 */
public final class TakServerConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TakServerConnection.class);
    private static final Duration NEGOTIATION_TIMEOUT = Duration.ofSeconds(60);

    public enum State { STOPPED, CONNECTING, CONNECTED, WAITING_TO_RETRY }

    /**
     * Where and how to connect. Key and trust stores are PKCS#12, as TAK data packages ship them. {@code checkName}
     * false lets a server with its own trust store be reached by an address its certificate does not name; without
     * a trust store of its own the name is always checked.
     */
    public record Config(String name, String host, int port, boolean tls, Path clientCert, char[] clientCertPassword,
                         Path trustStore, char[] trustStorePassword, boolean checkName) {
        public Config(String name, String host, int port, boolean tls, Path clientCert, char[] clientCertPassword,
                      Path trustStore, char[] trustStorePassword) {
            this(name, host, port, tls, clientCert, clientCertPassword, trustStore, trustStorePassword, true);
        }

        public Config {
            if (host == null || host.isBlank()) {
                throw new IllegalArgumentException("server host is empty");
            }
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("port out of range: " + port);
            }
        }

        public String label() {
            return name == null || name.isBlank() ? host + ":" + port : name;
        }
    }

    private final Config config;
    private final String ownUid;
    private final CotSink sink;
    private final List<Consumer<State>> stateListeners = new CopyOnWriteArrayList<>();
    private final LinkedBlockingQueue<CotEvent> outbox = new LinkedBlockingQueue<>(10_000);
    private volatile State state = State.STOPPED;
    private volatile String lastError = "";
    private volatile boolean running;
    private volatile boolean protobuf;
    // no XML may follow our protocol request until the server answers
    private volatile boolean negotiating;
    private final Object writeLock = new Object();
    private volatile Socket socket;
    private Thread worker;

    public TakServerConnection(Config config, String ownUid, CotSink sink) {
        this.config = config;
        this.ownUid = ownUid;
        this.sink = sink;
    }

    public Config config() {
        return config;
    }

    public State state() {
        return state;
    }

    public String lastError() {
        return lastError;
    }

    public boolean usesProtobuf() {
        return protobuf;
    }

    public void addStateListener(Consumer<State> l) {
        stateListeners.add(l);
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        worker = new Thread(this::runLoop, "sa-takserver-" + config.label());
        worker.setDaemon(true);
        worker.start();
    }

    /** Queues an event; dropped with a log line when the outbox is full. */
    public void send(CotEvent e) {
        if (state == State.CONNECTED && !outbox.offer(e)) {
            LOG.warn("outbox to {} is full, dropping {}", config.label(), e.uid());
        }
    }

    @Override
    public synchronized void close() {
        running = false;
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // closing to stop the reader; nothing else to do
            }
        }
        if (worker != null) {
            worker.interrupt();
        }
        setState(State.STOPPED);
    }

    private void runLoop() {
        long backoff = 2_000;
        while (running) {
            setState(State.CONNECTING);
            try (Socket s = open()) {
                socket = s;
                backoff = 2_000;
                lastError = "";
                protobuf = false;
                negotiating = false;
                setState(State.CONNECTED);
                session(s);
            } catch (IOException | GeneralSecurityException | CotFormatException e) {
                lastError = e.getMessage() == null ? e.toString() : e.getMessage();
                if (running) {
                    LOG.info("{}: {}", config.label(), lastError);
                }
            } finally {
                socket = null;
                outbox.clear();
            }
            if (!running) {
                break;
            }
            setState(State.WAITING_TO_RETRY);
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                break;
            }
            backoff = Math.min(backoff * 2, 60_000);
        }
        setState(State.STOPPED);
    }

    /** Opens the connection; package-private so the TLS name check can be tested against a local server. */
    Socket open() throws IOException, GeneralSecurityException {
        InetSocketAddress addr = new InetSocketAddress(config.host(), config.port());
        if (!config.tls()) {
            Socket s = new Socket();
            s.connect(addr, 10_000);
            s.setKeepAlive(true);
            s.setTcpNoDelay(true);
            return s;
        }
        SSLContext ssl = SSLContext.getInstance("TLS");
        KeyManagerFactory kmf = null;
        if (config.clientCert() != null) {
            KeyStore ks = load(config.clientCert(), config.clientCertPassword());
            kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, config.clientCertPassword());
        }
        TrustManagerFactory tmf = null;
        if (config.trustStore() != null) {
            KeyStore ts = load(config.trustStore(), config.trustStorePassword());
            tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);
        }
        ssl.init(kmf == null ? null : kmf.getKeyManagers(), tmf == null ? null : tmf.getTrustManagers(), null);
        Socket raw = new Socket();
        raw.connect(addr, 10_000);
        raw.setKeepAlive(true);
        raw.setTcpNoDelay(true);
        SSLSocket s = (SSLSocket) ssl.getSocketFactory().createSocket(raw, config.host(), config.port(), true);
        // the certificate must name this server, or any certificate the trust store accepts could stand in for it
        SSLParameters params = s.getSSLParameters();
        if (config.checkName() || config.trustStore() == null) {
            params.setEndpointIdentificationAlgorithm("HTTPS");
        }
        s.setSSLParameters(params);
        try {
            s.startHandshake();
        } catch (SSLHandshakeException e) {
            s.close();
            if (nameMismatch(e)) {
                throw new SSLHandshakeException("the server's certificate does not name " + config.host()
                    + "; connect by the name on its certificate, or turn off the name check for this server");
            }
            throw e;
        }
        return s;
    }

    // Java says "No subject alternative names matching" or "No name matching" when the name check fails
    private static boolean nameMismatch(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage();
            if (m != null && (m.contains("No subject alternative") || m.contains("No name matching"))) {
                return true;
            }
        }
        return false;
    }

    private static KeyStore load(Path p, char[] password) throws IOException, GeneralSecurityException {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(p)) {
            ks.load(in, password);
        }
        return ks;
    }

    private void session(Socket s) throws IOException {
        StreamDecoder decoder = new StreamDecoder();
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        Thread writer = new Thread(() -> writeLoop(out), "sa-takserver-tx-" + config.label());
        writer.setDaemon(true);
        writer.start();
        byte[] buf = new byte[64 * 1024];
        Instant requestedAt = null;
        try {
            int n;
            while (running && (n = in.read(buf)) >= 0) {
                for (CotEvent e : decoder.feed(buf, 0, n)) {
                    switch (e.type()) {
                        case "t-x-takp-v" -> {
                            if (requestedAt == null && offersVersion1(e)) {
                                decoder.expectResponse();
                                requestedAt = Instant.now();
                                negotiating = true;
                                writeDirect(out, CotXml.write(control("t-x-takp-q", "TakRequest", Map.of("version", "1")))
                                    .getBytes(StandardCharsets.UTF_8));
                            }
                        }
                        case "t-x-takp-r" -> {
                            protobuf = decoder.isProtobuf();
                            negotiating = false;
                            LOG.info("{}: TAK protocol {}", config.label(), protobuf ? "v1 (protobuf)" : "stays XML");
                        }
                        default -> sink.accept(e, "server:" + config.label());
                    }
                }
                if (requestedAt != null && !decoder.isProtobuf()
                    && Duration.between(requestedAt, Instant.now()).compareTo(NEGOTIATION_TIMEOUT) > 0) {
                    throw new IOException("server never answered the protocol request");
                }
            }
        } finally {
            writer.interrupt();
        }
    }

    private void writeLoop(OutputStream out) {
        try {
            while (running && !Thread.currentThread().isInterrupted()) {
                if (negotiating) {
                    Thread.sleep(50);
                    continue;
                }
                CotEvent e = outbox.poll(1, TimeUnit.SECONDS);
                if (e == null) {
                    continue;
                }
                byte[] bytes = protobuf ? TakProtocol.encodeStreamFrame(e)
                    : CotXml.write(e).getBytes(StandardCharsets.UTF_8);
                writeDirect(out, bytes);
            }
        } catch (InterruptedException ignored) {
            // session ended
        } catch (IOException e) {
            LOG.debug("{}: write failed: {}", config.label(), e.getMessage());
        }
    }

    private void writeDirect(OutputStream out, byte[] bytes) throws IOException {
        synchronized (writeLock) {
            out.write(bytes);
            out.flush();
        }
    }

    private static boolean offersVersion1(CotEvent e) {
        return e.detailChild("TakControl").map(c -> c.children().stream()
            .anyMatch(x -> x.name().equals("TakProtocolSupport") && "1".equals(x.attr("version"))))
            .orElse(false);
    }

    private CotEvent control(String type, String element, Map<String, String> attrs) {
        Instant now = Instant.now();
        XmlElement detail = new XmlElement("detail", Map.of(),
            List.of(new XmlElement("TakControl", Map.of(), List.of(XmlElement.of(element, attrs)), "")), "");
        return new CotEvent("protouid", type, "m-g", now, now, now.plusSeconds(60), 0, 0, 0, 999_999, 999_999,
            detail, null, null, null);
    }

    private void setState(State s) {
        if (state == s) {
            return;
        }
        state = s;
        for (Consumer<State> l : stateListeners) {
            l.accept(s);
        }
    }

    String ownUid() {
        return ownUid;
    }
}
