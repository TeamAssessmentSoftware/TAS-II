package sa.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.UUID;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests that the TLS connection checks the server's name on its certificate. */
class TlsNameCheckTest {

    // Random password for this test's key stores.
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final char[] PASS = PASSWORD.toCharArray();
    @TempDir
    static Path dir;
    private static Path trust;
    private static SSLServerSocket server;

    @BeforeAll
    static void startServer() throws Exception {
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Path keys = dir.resolve("server.p12");
        Path cert = dir.resolve("server.cer");
        trust = dir.resolve("trust.p12");
        run(keytool, "-genkeypair", "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=localhost", "-ext", "SAN=dns:localhost", "-validity", "2", "-storetype", "PKCS12",
            "-keystore", keys.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD);
        run(keytool, "-exportcert", "-alias", "server", "-keystore", keys.toString(), "-storepass", PASSWORD,
            "-file", cert.toString());
        run(keytool, "-importcert", "-noprompt", "-alias", "server", "-file", cert.toString(), "-storetype", "PKCS12",
            "-keystore", trust.toString(), "-storepass", PASSWORD);
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keys)) {
            ks.load(in, PASS);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, PASS);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        server = (SSLServerSocket) ctx.getServerSocketFactory().createServerSocket(0, 8, InetAddress.getLoopbackAddress());
        Thread.startVirtualThread(() -> {
            while (!server.isClosed()) {
                try (SSLSocket s = (SSLSocket) server.accept()) {
                    s.startHandshake();
                } catch (Exception e) {
                    // The client refused the certificate.
                }
            }
        });
    }

    private static void run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assertThat(p.waitFor()).as(String.join(" ", cmd)).isZero();
    }

    private static Socket open(String host, boolean checkName) throws Exception {
        TakServerConnection.Config cfg = new TakServerConnection.Config("test", host, server.getLocalPort(), true,
            null, null, trust, PASS, checkName);
        return new TakServerConnection(cfg, "TAS2-test", (e, src) -> { }).open();
    }

    @Test
    void theNameOnTheCertificateConnects() throws Exception {
        try (Socket s = open("localhost", true)) {
            assertThat(s.isConnected()).isTrue();
        }
    }

    @Test
    void anAddressTheCertificateDoesNotNameIsRefused() {
        assertThatThrownBy(() -> open("127.0.0.1", true)).isInstanceOf(SSLHandshakeException.class)
            .hasMessageContaining("does not name 127.0.0.1");
    }

    @Test
    void aServerOutsideTheTrustStoreStopsInsteadOfRetrying() throws Exception {
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Path otherKeys = dir.resolve("other.p12");
        Path otherCert = dir.resolve("other.cer");
        Path otherTrust = dir.resolve("other-trust.p12");
        run(keytool, "-genkeypair", "-alias", "other", "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=other", "-validity", "2", "-storetype", "PKCS12",
            "-keystore", otherKeys.toString(), "-storepass", PASSWORD, "-keypass", PASSWORD);
        run(keytool, "-exportcert", "-alias", "other", "-keystore", otherKeys.toString(), "-storepass", PASSWORD,
            "-file", otherCert.toString());
        run(keytool, "-importcert", "-noprompt", "-alias", "other", "-file", otherCert.toString(), "-storetype",
            "PKCS12", "-keystore", otherTrust.toString(), "-storepass", PASSWORD);
        TakServerConnection c = new TakServerConnection(new TakServerConnection.Config("test", "localhost",
            server.getLocalPort(), true, null, null, otherTrust, PASS, true), "TAS2-test", (e, src) -> { });
        assertThatThrownBy(c::open).isInstanceOf(TakServerConnection.UntrustedServer.class)
            .hasMessageContaining("enroll with it again");
        java.util.concurrent.CountDownLatch stopped = new java.util.concurrent.CountDownLatch(1);
        c.addStateListener(st -> {
            if (st == TakServerConnection.State.STOPPED) {
                stopped.countDown();
            }
        });
        c.start();
        try {
            assertThat(stopped.await(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(c.lastError()).contains("enroll with it again");
        } finally {
            c.close();
        }
    }

    @Test
    void aPrivateTrustStoreMayTurnTheCheckOff() throws Exception {
        try (Socket s = open("127.0.0.1", false)) {
            assertThat(s.isConnected()).isTrue();
        }
    }
}
