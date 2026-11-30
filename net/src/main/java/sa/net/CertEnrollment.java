package sa.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import sa.core.pki.CertRequest;

/** TAK Server certificate enrollment, which trades a user name and password for a client certificate. */
public final class CertEnrollment {

    /** Who enrolls, where, and as which device. */
    public record Login(String host, int port, String user, char[] password, String clientUid, String clientVersion) {
    }

    /** What the enrollment port's certificate is checked against, with an optional pinned SHA-256 fingerprint. */
    public record Trust(Path trustStore, char[] trustStorePassword, String pinnedSha256, boolean checkName) {

        /** Trusts the system's certificate authorities only. */
        public static Trust system() {
            return new Trust(null, null, null, true);
        }
    }

    /** The signed client certificate with its key and the server's certificate authorities. */
    public record Result(KeyPair keys, X509Certificate certificate, List<X509Certificate> authorities) {
    }

    /** The enrollment port showed a certificate nothing trusts, described so the user can decide to pin it. */
    public static final class UntrustedServer extends IOException {
        private static final long serialVersionUID = 1L;
        private final transient X509Certificate certificate;

        UntrustedServer(X509Certificate certificate, Throwable cause) {
            super("the server's certificate is not trusted", cause);
            this.certificate = certificate;
        }

        public X509Certificate certificate() {
            return certificate;
        }

        public String fingerprint() {
            return sha256(certificate);
        }
    }

    /** An answer from the server that means enrollment cannot go on, worded for the user. */
    public static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;
        private final int status;

        Refused(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    static final int MAX_RESPONSE = 1 << 20;
    private static final int TIMEOUT_MS = 20_000;
    private static final XMLInputFactory XML = XMLInputFactory.newFactory();

    static {
        XML.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XML.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        XML.setProperty(XMLInputFactory.IS_COALESCING, true);
    }

    private CertEnrollment() {
    }

    /** Runs the whole enrollment and returns the signed certificate; blocks, so call it off the UI thread. */
    public static Result enroll(Login login, Trust trust) throws IOException, GeneralSecurityException {
        String config = request(login, trust, "GET", "/Marti/api/tls/config", null);
        List<CertRequest.NamePart> subject = new ArrayList<>();
        subject.add(new CertRequest.NamePart("CN", login.user()));
        // TAK Server wants exactly its name entries after the CN, so an entry we cannot write is an error.
        for (CertRequest.NamePart p : nameEntries(config)) {
            if (!CertRequest.knows(p.name())) {
                throw new GeneralSecurityException("the server asks for a certificate name part TAS II cannot write: "
                    + p.name());
            }
            subject.add(p);
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair keys = g.generateKeyPair();
        String csr = CertRequest.base64(subject, keys);
        String path = "/Marti/api/tls/signClient/v2?clientUid=" + URLEncoder.encode(login.clientUid(), StandardCharsets.UTF_8)
            + "&version=" + URLEncoder.encode(login.clientVersion(), StandardCharsets.UTF_8);
        List<X509Certificate> signed = enrollment(request(login, trust, "POST", path, csr));
        X509Certificate cert = signed.getFirst();
        if (!cert.getPublicKey().equals(keys.getPublic())) {
            throw new GeneralSecurityException("the server signed a different key than ours");
        }
        return new Result(keys, cert, List.copyOf(signed.subList(1, signed.size())));
    }

    /** Writes the client certificate and key, and a trust store of the server's authorities, as PKCS#12 files. */
    public static void save(Result r, Path clientP12, Path trustP12, char[] password)
        throws IOException, GeneralSecurityException {
        KeyStore client = KeyStore.getInstance("PKCS12");
        client.load(null, null);
        List<Certificate> chain = new ArrayList<>();
        chain.add(r.certificate());
        chain.addAll(r.authorities());
        client.setKeyEntry("tak", r.keys().getPrivate(), password, chain.toArray(new Certificate[0]));
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        for (int i = 0; i < r.authorities().size(); i++) {
            trust.setCertificateEntry("ca" + i, r.authorities().get(i));
        }
        write(client, clientP12, password);
        write(trust, trustP12, password);
    }

    /** SHA-256 fingerprint of a certificate as colon-separated uppercase hex. */
    public static String sha256(X509Certificate c) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(c.getEncoded());
            return HexFormat.ofDelimiter(":").withUpperCase().formatHex(d);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // Writes a key store next to its final place first, so a failed write never leaves half a file.
    private static void write(KeyStore ks, Path target, char[] password) throws IOException, GeneralSecurityException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path tmp = Files.createTempFile(target.toAbsolutePath().getParent(), ".enroll", ".p12");
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                ks.store(out, password);
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // Sends one HTTPS request with basic authentication and returns the body of a 200 answer.
    static String request(Login login, Trust trust, String method, String path, String body)
        throws IOException, GeneralSecurityException {
        AtomicReference<X509Certificate> seen = new AtomicReference<>();
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, new TrustManager[] {trustManager(trust, seen)}, null);
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress(login.host(), login.port()), TIMEOUT_MS);
            raw.setSoTimeout(TIMEOUT_MS);
            try (SSLSocket s = (SSLSocket) ssl.getSocketFactory().createSocket(raw, login.host(), login.port(), true)) {
                SSLParameters params = s.getSSLParameters();
                // A confirmed fingerprint already names the exact certificate, so only the CAs need the name check.
                if (trust.pinnedSha256() == null && (trust.checkName() || trust.trustStore() == null)) {
                    params.setEndpointIdentificationAlgorithm("HTTPS");
                }
                s.setSSLParameters(params);
                try {
                    s.startHandshake();
                } catch (SSLHandshakeException e) {
                    if (seen.get() != null) {
                        throw new UntrustedServer(seen.get(), e);
                    }
                    throw e;
                }
                byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.US_ASCII);
                String auth = Base64.getEncoder().encodeToString(
                    (login.user() + ":" + new String(login.password())).getBytes(StandardCharsets.UTF_8));
                String head = method + " " + path + " HTTP/1.1\r\n"
                    + "Host: " + hostHeader(login) + "\r\n"
                    + "Authorization: Basic " + auth + "\r\n"
                    + "Accept: application/xml\r\n"
                    + "User-Agent: " + login.clientVersion() + "\r\n"
                    + "Connection: close\r\n"
                    + (body == null ? "" : "Content-Type: text/plain; charset=us-ascii\r\n")
                    + "Content-Length: " + payload.length + "\r\n\r\n";
                OutputStream out = s.getOutputStream();
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.write(payload);
                out.flush();
                return answer(s.getInputStream(), login);
            }
        }
    }

    private static String hostHeader(Login login) {
        String h = login.host().contains(":") && !login.host().startsWith("[") ? "[" + login.host() + "]" : login.host();
        return h + ":" + login.port();
    }

    // Reads an HTTP/1.1 answer, plain or chunked, and turns error codes into messages for the user.
    static String answer(InputStream in, Login login) throws IOException {
        String status = line(in);
        String[] parts = status.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
            throw new IOException("the enrollment port did not answer like a web server");
        }
        int code;
        try {
            code = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new IOException("the enrollment port sent a broken status line");
        }
        long length = -1;
        boolean chunked = false;
        for (String h; !(h = line(in)).isEmpty();) {
            int colon = h.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String name = h.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = h.substring(colon + 1).trim();
            if (name.equals("content-length")) {
                try {
                    length = Long.parseLong(value);
                } catch (NumberFormatException e) {
                    throw new IOException("the enrollment port sent a broken length");
                }
            } else if (name.equals("transfer-encoding") && value.toLowerCase(Locale.ROOT).contains("chunked")) {
                chunked = true;
            }
        }
        byte[] body = chunked ? chunks(in) : length >= 0 ? exactly(in, length) : untilClose(in);
        if (code == 200) {
            return new String(body, StandardCharsets.UTF_8);
        }
        throw switch (code) {
            case 401 -> new Refused(code, "the server refused the user name or password");
            case 403 -> new Refused(code, "the server does not let " + login.user() + " enroll for a certificate");
            case 404 -> new Refused(code, "the server does not offer certificate enrollment on port " + login.port());
            case 400, 500 -> new Refused(code, "the server would not sign the request; check the user name, and that "
                + "certificate enrollment is set up on the server");
            default -> new Refused(code, "the server answered " + code + (parts.length > 2 ? " " + parts[2] : ""));
        };
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n';) {
            if (c < 0) {
                throw new IOException("the enrollment port closed the connection early");
            }
            if (b.size() > 8192) {
                throw new IOException("the enrollment port sent a header line that is too long");
            }
            b.write(c);
        }
        String s = b.toString(StandardCharsets.ISO_8859_1);
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static byte[] exactly(InputStream in, long length) throws IOException {
        if (length > MAX_RESPONSE) {
            throw new IOException("the enrollment answer is too large");
        }
        byte[] b = in.readNBytes((int) length);
        if (b.length != length) {
            throw new IOException("the enrollment port closed the connection early");
        }
        return b;
    }

    private static byte[] untilClose(InputStream in) throws IOException {
        byte[] b = in.readNBytes(MAX_RESPONSE + 1);
        if (b.length > MAX_RESPONSE) {
            throw new IOException("the enrollment answer is too large");
        }
        return b;
    }

    private static byte[] chunks(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String size = line(in);
            int semi = size.indexOf(';');
            long n;
            try {
                n = Long.parseLong((semi < 0 ? size : size.substring(0, semi)).trim(), 16);
            } catch (NumberFormatException e) {
                throw new IOException("the enrollment port sent a broken chunk");
            }
            if (n == 0) {
                while (!line(in).isEmpty()) {
                    // Trailer lines carry nothing we use.
                }
                return out.toByteArray();
            }
            if (n < 0 || out.size() + n > MAX_RESPONSE) {
                throw new IOException("the enrollment answer is too large");
            }
            out.writeBytes(exactly(in, n));
            line(in);
        }
    }

    // Trusts the user's trust store or the system's authorities, plus a pinned certificate, and keeps what it saw.
    private static X509TrustManager trustManager(Trust trust, AtomicReference<X509Certificate> seen)
        throws IOException, GeneralSecurityException {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        if (trust.trustStore() != null) {
            KeyStore ks = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(trust.trustStore())) {
                ks.load(in, trust.trustStorePassword());
            }
            f.init(ks);
        } else {
            f.init((KeyStore) null);
        }
        X509TrustManager base = null;
        for (TrustManager t : f.getTrustManagers()) {
            if (t instanceof X509TrustManager x) {
                base = x;
            }
        }
        if (base == null) {
            throw new GeneralSecurityException("no X.509 trust manager");
        }
        X509TrustManager checked = base;
        String pin = trust.pinnedSha256() == null ? null : normal(trust.pinnedSha256());
        return new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                throw new CertificateException("not a server");
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                if (chain == null || chain.length == 0) {
                    throw new CertificateException("the server sent no certificate");
                }
                // With a pin, only that exact certificate is accepted, never another one a CA signed.
                if (pin != null) {
                    if (pin.equals(normal(sha256(chain[0])))) {
                        chain[0].checkValidity();
                        return;
                    }
                    seen.set(chain[0]);
                    throw new CertificateException("the server's certificate is not the one confirmed earlier");
                }
                try {
                    checked.checkServerTrusted(chain, auth);
                } catch (CertificateException e) {
                    seen.set(chain[0]);
                    throw e;
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return checked.getAcceptedIssuers();
            }
        };
    }

    private static String normal(String fingerprint) {
        return fingerprint.replace(":", "").replace(" ", "").toUpperCase(Locale.ROOT);
    }

    // Reads the subject name parts from the certificateConfig answer.
    static List<CertRequest.NamePart> nameEntries(String xml) throws IOException {
        List<CertRequest.NamePart> out = new ArrayList<>();
        try {
            XMLStreamReader r = XML.createXMLStreamReader(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            while (r.hasNext()) {
                if (r.next() == XMLStreamConstants.START_ELEMENT && r.getLocalName().equals("nameEntry")) {
                    String name = r.getAttributeValue(null, "name");
                    String value = r.getAttributeValue(null, "value");
                    if (name != null && value != null && !name.isBlank()) {
                        out.add(new CertRequest.NamePart(name.trim(), value));
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw new IOException("the server's certificate settings could not be read: " + e.getMessage(), e);
        }
        return out;
    }

    // Reads the signed certificate and the authorities from the enrollment answer, signed certificate first.
    static List<X509Certificate> enrollment(String xml) throws IOException, GeneralSecurityException {
        List<X509Certificate> out = new ArrayList<>();
        X509Certificate signed = null;
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        try {
            XMLStreamReader r = XML.createXMLStreamReader(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            while (r.hasNext()) {
                if (r.next() != XMLStreamConstants.START_ELEMENT) {
                    continue;
                }
                String name = r.getLocalName();
                if (name.equals("signedCert") || name.equals("ca")) {
                    X509Certificate c = (X509Certificate) cf.generateCertificate(
                        new ByteArrayInputStream(pem(r.getElementText()).getBytes(StandardCharsets.US_ASCII)));
                    if (name.equals("signedCert")) {
                        signed = c;
                    } else {
                        out.add(c);
                    }
                }
            }
        } catch (XMLStreamException e) {
            throw new IOException("the server's enrollment answer could not be read: " + e.getMessage(), e);
        }
        if (signed == null) {
            throw new IOException("the server's enrollment answer has no certificate");
        }
        out.addFirst(signed);
        return out;
    }

    // Adds PEM banners when the server sent bare base64.
    private static String pem(String text) {
        String t = text.strip();
        return t.startsWith("-----BEGIN") ? t : "-----BEGIN CERTIFICATE-----\n" + t + "\n-----END CERTIFICATE-----\n";
    }
}
