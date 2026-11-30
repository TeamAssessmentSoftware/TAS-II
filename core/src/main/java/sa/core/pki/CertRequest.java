package sa.core.pki;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** PKCS#10 certificate signing requests for an RSA key, signed with SHA-256, as TAK Server enrollment takes them. */
public final class CertRequest {

    /** One part of the subject name, such as CN=alice or O=TAK. */
    public record NamePart(String name, String value) {
    }

    private static final int UTF8 = 0x0c;
    private static final int PRINTABLE = 0x13;
    private static final int IA5 = 0x16;

    // Subject name attributes by their short names, with the string type each is written as.
    private static final Map<String, Attr> ATTRS = Map.of(
        "CN", new Attr(new int[] {2, 5, 4, 3}, UTF8),
        "O", new Attr(new int[] {2, 5, 4, 10}, UTF8),
        "OU", new Attr(new int[] {2, 5, 4, 11}, UTF8),
        "L", new Attr(new int[] {2, 5, 4, 7}, UTF8),
        "ST", new Attr(new int[] {2, 5, 4, 8}, UTF8),
        "C", new Attr(new int[] {2, 5, 4, 6}, PRINTABLE),
        "EMAILADDRESS", new Attr(new int[] {1, 2, 840, 113549, 1, 9, 1}, IA5),
        "E", new Attr(new int[] {1, 2, 840, 113549, 1, 9, 1}, IA5),
        "DC", new Attr(new int[] {0, 9, 2342, 19200300, 100, 1, 25}, IA5));

    private static final int[] SHA256_WITH_RSA = {1, 2, 840, 113549, 1, 1, 11};

    private record Attr(int[] oid, int stringTag) {
    }

    private CertRequest() {
    }

    /** True when the subject name part is one this class can write. */
    public static boolean knows(String name) {
        return ATTRS.containsKey(name.toUpperCase(Locale.ROOT));
    }

    /** Builds the DER request for the key pair, with the subject parts in the order given. */
    public static byte[] der(List<NamePart> subject, KeyPair keys) throws GeneralSecurityException {
        if (!(keys.getPublic() instanceof RSAPublicKey)) {
            throw new GeneralSecurityException("only RSA keys are supported");
        }
        byte[] info = info(subject, keys.getPublic().getEncoded());
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(keys.getPrivate());
        sig.update(info);
        return wrap(info, sig.sign());
    }

    // The signed part of the request, for a subject and a public key in its X.509 encoding.
    static byte[] info(List<NamePart> subject, byte[] publicKey) throws GeneralSecurityException {
        return seq(cat(integer(0), name(subject), publicKey, tlv(0xa0, new byte[0])));
    }

    // Puts the signed part and its SHA-256 with RSA signature together into the request.
    static byte[] wrap(byte[] info, byte[] signature) {
        byte[] algorithm = seq(cat(oid(SHA256_WITH_RSA), new byte[] {0x05, 0x00}));
        byte[] bits = new byte[signature.length + 1];
        System.arraycopy(signature, 0, bits, 1, signature.length);
        return seq(cat(info, algorithm, tlv(0x03, bits)));
    }

    /** The request as TAK Server's signClient takes it, base64 without PEM banners. */
    public static String base64(List<NamePart> subject, KeyPair keys) throws GeneralSecurityException {
        return Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der(subject, keys));
    }

    private static byte[] name(List<NamePart> subject) throws GeneralSecurityException {
        ByteArrayOutputStream rdns = new ByteArrayOutputStream();
        for (NamePart p : subject) {
            Attr a = ATTRS.get(p.name().toUpperCase(Locale.ROOT));
            if (a == null) {
                throw new GeneralSecurityException("unknown name part " + p.name());
            }
            byte[] value = p.value().getBytes(a.stringTag() == UTF8 ? StandardCharsets.UTF_8 : StandardCharsets.US_ASCII);
            if (a.stringTag() != UTF8 && !p.value().chars().allMatch(c -> c < 0x80)) {
                throw new GeneralSecurityException(p.name() + " must be plain ASCII");
            }
            rdns.writeBytes(tlv(0x31, seq(cat(oid(a.oid()), tlv(a.stringTag(), value)))));
        }
        return seq(rdns.toByteArray());
    }

    private static byte[] integer(int v) {
        return tlv(0x02, new byte[] {(byte) v});
    }

    private static byte[] oid(int[] arcs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(arcs[0] * 40 + arcs[1]);
        for (int i = 2; i < arcs.length; i++) {
            long v = arcs[i] & 0xffffffffL;
            int shift = 63 - Long.numberOfLeadingZeros(Math.max(v, 1));
            for (int s = shift - shift % 7; s > 0; s -= 7) {
                out.write((int) ((v >>> s) & 0x7f) | 0x80);
            }
            out.write((int) (v & 0x7f));
        }
        return tlv(0x06, out.toByteArray());
    }

    private static byte[] seq(byte[] body) {
        return tlv(0x30, body);
    }

    private static byte[] tlv(int tag, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 6);
        out.write(tag);
        int n = body.length;
        if (n < 0x80) {
            out.write(n);
        } else {
            int bytes = (32 - Integer.numberOfLeadingZeros(n) + 7) / 8;
            out.write(0x80 | bytes);
            for (int i = bytes - 1; i >= 0; i--) {
                out.write(n >>> (8 * i));
            }
        }
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }
}
