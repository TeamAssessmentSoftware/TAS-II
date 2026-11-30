package sa.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Enrolls against a small TLS server whose certificates and signatures come from the JDK's keytool. */
class CertEnrollmentTest {

    private static final char[] STORE_PASSWORD = "changeit".toCharArray();
    private static final String CONFIG = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
        + "<ns2:certificateConfig xmlns=\"http://bbn.com/marti/xml/config\" xmlns:ns2=\"com.bbn.marti.config\">"
        + "<nameEntries><nameEntry name=\"O\" value=\"TAK\"/><nameEntry name=\"OU\" value=\"TAK\"/></nameEntries>"
        + "</ns2:certificateConfig>";

    @TempDir
    Path dir;
    private SSLServerSocket server;
    private Thread serving;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile boolean chunked;
    private X509Certificate serverCert;
    private X509Certificate caCert;

    @BeforeEach
    void start() throws Exception {
        keytool("-genkeypair", "-alias", "ca", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Test CA,OU=TAK,O=TAK",
            "-ext", "bc:c", "-validity", "30", "-keystore", "ca.p12");
        keytool("-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=localhost",
            "-validity", "30", "-keystore", "server.p12");
        keytool("-certreq", "-alias", "server", "-keystore", "server.p12", "-file", "server.csr");
        keytool("-gencert", "-alias", "ca", "-keystore", "ca.p12", "-infile", "server.csr", "-outfile", "server.cer",
            "-ext", "san=dns:localhost,ip:127.0.0.1", "-rfc");
        keytool("-exportcert", "-alias", "ca", "-keystore", "ca.p12", "-file", "ca.cer", "-rfc");
        keytool("-importcert", "-noprompt", "-alias", "ca", "-keystore", "server.p12", "-file", "ca.cer");
        keytool("-importcert", "-alias", "server", "-keystore", "server.p12", "-file", "server.cer");
        keytool("-importcert", "-noprompt", "-alias", "ca", "-keystore", "ca-trust.p12", "-file", "ca.cer");
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        serverCert = (X509Certificate) cf.generateCertificate(Files.newInputStream(dir.resolve("server.cer")));
        caCert = (X509Certificate) cf.generateCertificate(Files.newInputStream(dir.resolve("ca.cer")));

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(dir.resolve("server.p12"))) {
            ks.load(in, STORE_PASSWORD);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, STORE_PASSWORD);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(kmf.getKeyManagers(), null, null);
        server = (SSLServerSocket) ssl.getServerSocketFactory().createServerSocket(0, 10, InetAddress.getLoopbackAddress());
        serving = new Thread(this::serve, "test-enrollment-server");
        serving.setDaemon(true);
        serving.start();
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
    }

    @Test
    void anUntrustedServerIsDescribedThenPinnedAndTheCertificateIsIssued() throws Exception {
        CertEnrollment.Login login = login("enroll-pass");
        assertThatThrownBy(() -> CertEnrollment.enroll(login, CertEnrollment.Trust.system()))
            .isInstanceOfSatisfying(CertEnrollment.UntrustedServer.class, u -> {
                assertThat(u.certificate()).isEqualTo(serverCert);
                assertThat(u.fingerprint()).isEqualTo(CertEnrollment.sha256(serverCert));
            });
        CertEnrollment.Result r = CertEnrollment.enroll(login,
            new CertEnrollment.Trust(null, null, CertEnrollment.sha256(serverCert).toLowerCase(Locale.ROOT), true));
        assertThat(r.certificate().getSubjectX500Principal().getName()).isEqualTo("OU=TAK,O=TAK,CN=alice");
        assertThat(r.certificate().getIssuerX500Principal()).isEqualTo(caCert.getSubjectX500Principal());
        assertThat(r.certificate().getPublicKey()).isEqualTo(r.keys().getPublic());
        assertThat(r.authorities()).containsExactly(caCert);

        String sign = requests.stream().filter(q -> q.startsWith("POST ")).findFirst().orElseThrow();
        assertThat(sign).startsWith("POST /Marti/api/tls/signClient/v2?clientUid=uid%3Aone&version=TAS-II%2Ftest HTTP/1.1");
        String basic = Base64.getEncoder().encodeToString("alice:enroll-pass".getBytes(StandardCharsets.UTF_8));
        assertThat(sign).contains("Authorization: Basic " + basic).contains("Accept: application/xml");
        assertThat(sign).doesNotContain("BEGIN CERTIFICATE REQUEST");
        assertThat(requests.stream().filter(q -> q.startsWith("GET /Marti/api/tls/config ")).findFirst().orElseThrow())
            .contains("Authorization: Basic " + basic);
    }

    @Test
    void aPinThatDoesNotMatchIsRefusedEvenWhenTheTrustStoreWouldAccept() {
        CertEnrollment.Trust wrongPin = new CertEnrollment.Trust(dir.resolve("ca-trust.p12"), STORE_PASSWORD,
            "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF", true);
        assertThatThrownBy(() -> CertEnrollment.enroll(login("enroll-pass"), wrongPin))
            .isInstanceOfSatisfying(CertEnrollment.UntrustedServer.class,
                u -> assertThat(u.certificate()).isEqualTo(serverCert));
    }

    @Test
    void aChunkedAnswerIsRead() throws Exception {
        chunked = true;
        CertEnrollment.Result r = CertEnrollment.enroll(login("enroll-pass"), trustingTheCa());
        assertThat(r.authorities()).containsExactly(caCert);
    }

    @Test
    void aWrongPasswordIsRefusedInWords() {
        assertThatThrownBy(() -> CertEnrollment.enroll(login("wrong"), trustingTheCa()))
            .isInstanceOfSatisfying(CertEnrollment.Refused.class, e -> {
                assertThat(e.status()).isEqualTo(401);
                assertThat(e.getMessage()).isEqualTo("the server refused the user name or password");
            });
    }

    @Test
    void theSavedFilesOpenAsTheServerConnectionsTlsSettings() throws Exception {
        CertEnrollment.Result r = CertEnrollment.enroll(login("enroll-pass"), trustingTheCa());
        char[] password = "file-pass".toCharArray();
        Path client = dir.resolve("certs/client.p12");
        Path trust = dir.resolve("certs/trust.p12");
        CertEnrollment.save(r, client, trust, password);
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(client)) {
            ks.load(in, password);
        }
        assertThat(ks.getCertificateChain("tak")).containsExactly(r.certificate(), caCert);
        assertThat(ks.getKey("tak", password)).isEqualTo(r.keys().getPrivate());
        assertThat(TakServerConnection.sslContext(new TakServerConnection.Config("t", "localhost", 8089, true, client,
            password, trust, password))).isNotNull();
    }

    // Runs against a real TAK Server named as host:port:user:password in SA_TEST_TAKSERVER.
    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "SA_TEST_TAKSERVER", matches = ".+")
    void enrollsWithARealTakServerAndStreamsWithTheCertificate() throws Exception {
        String[] f = System.getenv("SA_TEST_TAKSERVER").split(":", 4);
        CertEnrollment.Login login = new CertEnrollment.Login(f[0], Integer.parseInt(f[1]), f[2], f[3].toCharArray(),
            "tas-ii-live-test", "TAS-II/test");
        CertEnrollment.UntrustedServer untrusted = null;
        try {
            CertEnrollment.enroll(login, CertEnrollment.Trust.system());
        } catch (CertEnrollment.UntrustedServer u) {
            untrusted = u;
        }
        assertThat(untrusted).as("a TAK Server's own CA is not a system authority").isNotNull();
        CertEnrollment.Result r = CertEnrollment.enroll(login,
            new CertEnrollment.Trust(null, null, untrusted.fingerprint(), true));
        assertThat(r.certificate().getSubjectX500Principal().getName()).contains("CN=" + f[2]);
        char[] password = "live-test".toCharArray();
        Path client = dir.resolve("live-client.p12");
        Path trust = dir.resolve("live-trust.p12");
        CertEnrollment.save(r, client, trust, password);

        java.util.concurrent.CountDownLatch connected = new java.util.concurrent.CountDownLatch(1);
        TakServerConnection c = new TakServerConnection(new TakServerConnection.Config("live", f[0], 8089, true, client,
            password, trust, password, false), "tas-ii-live-test", (event, source) -> { });
        c.addStateListener(s -> {
            if (s == TakServerConnection.State.CONNECTED) {
                connected.countDown();
            }
        });
        try {
            c.start();
            assertThat(connected.await(90, java.util.concurrent.TimeUnit.SECONDS))
                .as("connected on 8089 with the enrolled certificate; last error: %s", c.lastError()).isTrue();
        } finally {
            c.close();
        }
    }

    @Test
    void readsTheNameEntriesInOrder() throws Exception {
        assertThat(CertEnrollment.nameEntries(CONFIG)).extracting(p -> p.name() + "=" + p.value())
            .containsExactly("O=TAK", "OU=TAK");
    }

    @Test
    void refusesADoctypeInAnswers() {
        assertThatThrownBy(() -> CertEnrollment.nameEntries("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
            + "<certificateConfig><nameEntries><nameEntry name=\"O\" value=\"&e;\"/></nameEntries></certificateConfig>"))
            .isInstanceOf(IOException.class);
    }

    private CertEnrollment.Login login(String password) {
        return new CertEnrollment.Login("localhost", server.getLocalPort(), "alice", password.toCharArray(), "uid:one",
            "TAS-II/test");
    }

    private CertEnrollment.Trust trustingTheCa() {
        return new CertEnrollment.Trust(dir.resolve("ca-trust.p12"), STORE_PASSWORD, null, true);
    }

    // Answers each request on its own connection, the way a TAK Server's enrollment port does.
    private void serve() {
        while (!server.isClosed()) {
            try (SSLSocket s = (SSLSocket) server.accept()) {
                InputStream in = s.getInputStream();
                StringBuilder head = new StringBuilder();
                int length = 0;
                for (String line; !(line = line(in)).isEmpty();) {
                    head.append(line).append('\n');
                    if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                        length = Integer.parseInt(line.substring(15).trim());
                    }
                }
                String body = new String(in.readNBytes(length), StandardCharsets.US_ASCII);
                requests.add(head + body);
                answer(s.getOutputStream(), head.toString(), body);
            } catch (IOException e) {
                // A client that hung up, or the test closing the server.
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private void answer(OutputStream out, String head, String body) throws Exception {
        String auth = "Authorization: Basic " + Base64.getEncoder().encodeToString(
            "alice:enroll-pass".getBytes(StandardCharsets.UTF_8));
        if (!head.contains(auth)) {
            out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            return;
        }
        if (head.startsWith("GET /Marti/api/tls/config ")) {
            send(out, CONFIG);
            return;
        }
        Path csr = Files.createTempFile(dir, "client", ".csr");
        Files.writeString(csr, "-----BEGIN NEW CERTIFICATE REQUEST-----\n" + body.strip()
            + "\n-----END NEW CERTIFICATE REQUEST-----\n");
        Path cer = Files.createTempFile(dir, "client", ".cer");
        Files.delete(cer);
        keytool("-gencert", "-alias", "ca", "-keystore", "ca.p12", "-infile", csr.getFileName().toString(), "-outfile",
            cer.getFileName().toString());
        String signed = Base64.getEncoder().encodeToString(Files.readAllBytes(cer));
        String ca = Base64.getEncoder().encodeToString(caCert.getEncoded());
        send(out, "<?xml version=\"1.0\" encoding=\"UTF-8\"?><enrollment><signedCert>" + signed + "</signedCert><ca>"
            + ca + "</ca></enrollment>");
    }

    private void send(OutputStream out, String xml) throws IOException {
        byte[] b = xml.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (chunked) {
            o.writeBytes("HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nTransfer-Encoding: chunked\r\n\r\n"
                .getBytes(StandardCharsets.US_ASCII));
            int half = b.length / 2;
            for (byte[] part : List.of(Arrays.copyOfRange(b, 0, half), Arrays.copyOfRange(b, half, b.length))) {
                o.writeBytes((Integer.toHexString(part.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                o.writeBytes(part);
                o.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
            }
            o.writeBytes("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        } else {
            o.writeBytes(("HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: " + b.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            o.writeBytes(b);
        }
        out.write(o.toByteArray());
        out.flush();
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n';) {
            if (c < 0) {
                throw new IOException("closed");
            }
            if (c != '\r') {
                b.write(c);
            }
        }
        return b.toString(StandardCharsets.US_ASCII);
    }

    private synchronized void keytool(String... args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        cmd.addAll(List.of(args));
        cmd.addAll(List.of("-storepass", new String(STORE_PASSWORD), "-storetype", "PKCS12"));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        byte[] output = p.getInputStream().readAllBytes();
        if (p.waitFor() != 0) {
            throw new IllegalStateException("keytool " + String.join(" ", args) + " failed: "
                + new String(output, StandardCharsets.UTF_8));
        }
    }
}
