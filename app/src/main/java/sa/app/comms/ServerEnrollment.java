package sa.app.comms;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import sa.app.Product;
import sa.app.Settings;
import sa.net.CertEnrollment;
import sa.net.TakServerConnection;

/** Enrolls with a TAK Server for a client certificate and keeps it, with its password in the keychain. */
public final class ServerEnrollment {

    /** Where to enroll and how to check the enrollment port's certificate. */
    public record Request(String label, String host, int streamPort, int enrollPort, String user, char[] password,
                          java.nio.file.Path trustStore, char[] trustStorePassword, String pinnedSha256,
                          boolean checkName) {
    }

    private ServerEnrollment() {
    }

    /** Runs enrollment, saves the certificate files and returns the TLS settings that use them; blocks. */
    public static TakServerConnection.Config enroll(Settings settings, String selfUid, Request r)
        throws IOException, GeneralSecurityException {
        CertEnrollment.Result result = CertEnrollment.enroll(
            new CertEnrollment.Login(r.host(), r.enrollPort(), r.user(), r.password(), selfUid, Product.userAgent()),
            new CertEnrollment.Trust(r.trustStore(), r.trustStorePassword(), r.pinnedSha256(), r.checkName()));
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        char[] filePassword = Base64.getUrlEncoder().withoutPadding().encodeToString(random).toCharArray();
        Path dir = folder();
        Files.createDirectories(dir);
        Product.makePrivate(dir);
        CertEnrollment.save(result, clientFile(r.label()), trustFile(r.label()), filePassword);
        settings.setKey(keyName(r.label()), new String(filePassword));
        return config(r.label(), r.host(), r.streamPort(), r.checkName(), filePassword);
    }

    /** TLS settings for a server enrolled earlier, or null when its files or password are gone. */
    public static TakServerConnection.Config saved(Settings settings, String label, String host, int port,
                                                   boolean checkName) {
        String password = settings.key(keyName(label));
        if (password.isEmpty() || !Files.isRegularFile(clientFile(label)) || !Files.isRegularFile(trustFile(label))) {
            return null;
        }
        return config(label, host, port, checkName, password.toCharArray());
    }

    /** Deletes a server's enrolled certificate files and its password. */
    public static void forget(Settings settings, String label) {
        try {
            Files.deleteIfExists(clientFile(label));
            Files.deleteIfExists(trustFile(label));
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(ServerEnrollment.class).warn("could not delete the certificates of {}: {}",
                label, e.getMessage());
        }
        settings.setKey(keyName(label), "");
    }

    /** True when this server's certificate came from enrollment. */
    public static boolean isEnrolled(TakServerConnection.Config c) {
        return c.clientCert() != null && c.clientCert().equals(clientFile(c.label()));
    }

    static Path folder() {
        return Product.dataDir().resolve("certs");
    }

    static Path clientFile(String label) {
        return folder().resolve(safe(label) + "-client.p12");
    }

    static Path trustFile(String label) {
        return folder().resolve(safe(label) + "-truststore.p12");
    }

    static String keyName(String label) {
        return "keys.takserver." + safe(label);
    }

    // Keeps letters, digits, dots, dashes and underscores so a server name is a safe file name.
    static String safe(String label) {
        String s = label.replaceAll("[^A-Za-z0-9._-]", "_");
        return s.isEmpty() || s.startsWith(".") ? "_" + s : s;
    }

    private static TakServerConnection.Config config(String label, String host, int port, boolean checkName,
                                                     char[] password) {
        return new TakServerConnection.Config(label, host, port, true, clientFile(label), password, trustFile(label),
            password.clone(), checkName);
    }
}
