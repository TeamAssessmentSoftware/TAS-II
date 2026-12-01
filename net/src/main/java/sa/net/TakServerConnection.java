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

/** Streaming TAK Server connection over TCP or TLS that reconnects until stopped. */
public final class TakServerConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(TakServerConnection.class);
    private static final Duration NEGOTIATION_TIMEOUT = Duration.ofSeconds(60);

    public enum State { STOPPED, CONNECTING, CONNECTED, WAITING_TO_RETRY }

    /** The server's certificate is not signed by an authority this connection trusts, so retrying cannot help. */
    public static final class UntrustedServer extends SSLHandshakeException {
        UntrustedServer(String host, int port) {
            super("the server at " + host + ":" + port + " is not signed by an authority this connection trusts; "
                + "if the server changed, enroll with it again");
        }
    }

    /** Connection settings, with PKCS#12 key and trust stores. */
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
    // Hold XML until the server answers our protocol request.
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

    /** Queues an event, dropping it when the outbox is full. */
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
                // Closing stops the reader.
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
            } catch (UntrustedServer e) {
                lastError = e.getMessage();
                LOG.warn("{}: {}", config.label(), lastError);
                running = false;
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

    /** Opens the socket, package-private for the TLS name test. */
    Socket open() throws IOException, GeneralSecurityException {
        InetSocketAddress addr = new InetSocketAddress(config.host(), config.port());
        if (!config.tls()) {
            Socket s = new Socket();
            s.connect(addr, 10_000);
            s.setKeepAlive(true);
            s.setTcpNoDelay(true);
            return s;
        }
        SSLContext ssl = sslContext(config);
        Socket raw = new Socket();
        raw.connect(addr, 10_000);
        raw.setKeepAlive(true);
        raw.setTcpNoDelay(true);
        SSLSocket s = (SSLSocket) ssl.getSocketFactory().createSocket(raw, config.host(), config.port(), true);
        // Require the certificate to name this server.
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
            if (notTrusted(e)) {
                throw new UntrustedServer(config.host(), config.port());
            }
            throw e;
        }
        return s;
    }

    // True when no trusted authority signed the server's certificate chain.
    private static boolean notTrusted(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.security.cert.CertPathBuilderException
                || t instanceof java.security.cert.CertPathValidatorException) {
                return true;
            }
        }
        return false;
    }

    // Matches Java's name check failure messages.
    private static boolean nameMismatch(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage();
            if (m != null && (m.contains("No subject alternative") || m.contains("No name matching"))) {
                return true;
            }
        }
        return false;
    }

    /** TLS settings for a server with its client certificate and trust store. */
    public static SSLContext sslContext(Config config) throws IOException, GeneralSecurityException {
        SSLContext ssl = SSLContext.getInstance("TLS");
        KeyManagerFactory kmf = null;
        if (config.clientCert() != null) {
            KeyStore ks = load(config.clientCert(), config.clientCertPassword());
            kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, config.clientCertPassword());
        }
        javax.net.ssl.TrustManager[] trust = null;
        if (config.trustStore() != null) {
            KeyStore ts = load(config.trustStore(), config.trustStorePassword());
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);
            trust = tmf.getTrustManagers();
            if (trustSystemCas) {
                TrustManagerFactory system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                system.init((KeyStore) null);
                trust = new javax.net.ssl.TrustManager[] {new EitherTrust(x509(trust), x509(system.getTrustManagers()))};
            }
        }
        ssl.init(kmf == null ? null : kmf.getKeyManagers(), trust, null);
        return ssl;
    }

    /** When true, a server with its own trust store is also trusted through the system certificate authorities. */
    public static volatile boolean trustSystemCas;

    private static javax.net.ssl.X509TrustManager x509(javax.net.ssl.TrustManager[] all) throws GeneralSecurityException {
        for (javax.net.ssl.TrustManager t : all) {
            if (t instanceof javax.net.ssl.X509TrustManager x) {
                return x;
            }
        }
        throw new GeneralSecurityException("no X.509 trust manager");
    }

    // Trusts a server chain that either the server's own trust store or the system store accepts.
    private record EitherTrust(javax.net.ssl.X509TrustManager first, javax.net.ssl.X509TrustManager second)
        implements javax.net.ssl.X509TrustManager {

        @Override
        public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String auth)
            throws java.security.cert.CertificateException {
            first.checkClientTrusted(chain, auth);
        }

        @Override
        public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String auth)
            throws java.security.cert.CertificateException {
            try {
                first.checkServerTrusted(chain, auth);
            } catch (java.security.cert.CertificateException e) {
                second.checkServerTrusted(chain, auth);
            }
        }

        @Override
        public java.security.cert.X509Certificate[] getAcceptedIssuers() {
            java.security.cert.X509Certificate[] a = first.getAcceptedIssuers();
            java.security.cert.X509Certificate[] b = second.getAcceptedIssuers();
            java.security.cert.X509Certificate[] out = java.util.Arrays.copyOf(a, a.length + b.length);
            System.arraycopy(b, 0, out, a.length, b.length);
            return out;
        }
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
            // Session ended.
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
