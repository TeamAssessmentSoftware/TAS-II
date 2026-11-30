package sa.core.pki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.core.Vectors;

class CertRequestTest {

    @Test
    void matchesTheCryptographyPackageByteForByte() throws Exception {
        JsonObject root = Vectors.load("csr.json");
        int checked = 0;
        for (JsonElement el : root.getAsJsonArray("cases")) {
            JsonObject c = el.getAsJsonObject();
            byte[] publicKey = Base64.getDecoder().decode(c.get("publicKey").getAsString());
            List<CertRequest.NamePart> subject = new ArrayList<>();
            for (JsonElement p : c.getAsJsonArray("subject")) {
                subject.add(new CertRequest.NamePart(p.getAsJsonArray().get(0).getAsString(),
                    p.getAsJsonArray().get(1).getAsString()));
            }
            byte[] info = CertRequest.info(subject, publicKey);
            assertThat(info).as("signed part for %s", subject)
                .isEqualTo(Base64.getDecoder().decode(c.get("info").getAsString()));
            assertThat(CertRequest.wrap(info, Base64.getDecoder().decode(c.get("signature").getAsString())))
                .as("request for %s", subject).isEqualTo(Base64.getDecoder().decode(c.get("csr").getAsString()));
            checked++;
        }
        assertThat(checked).isEqualTo(5);
    }

    @Test
    void signsTheRequestWithItsOwnKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair keys = g.generateKeyPair();
        List<CertRequest.NamePart> subject = List.of(new CertRequest.NamePart("CN", "alice"),
            new CertRequest.NamePart("O", "TAK"));
        byte[] der = CertRequest.der(subject, keys);
        byte[] info = CertRequest.info(subject, keys.getPublic().getEncoded());
        // The signature is the last 256 bytes for a 2048 bit key.
        byte[] signature = Arrays.copyOfRange(der, der.length - 256, der.length);
        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(keys.getPublic());
        verify.update(info);
        assertThat(verify.verify(signature)).isTrue();
        assertThat(CertRequest.wrap(info, signature)).isEqualTo(der);
        assertThat(Base64.getMimeDecoder().decode(CertRequest.base64(subject, keys))).hasSize(der.length);
    }

    @Test
    void refusesNamesItCannotWrite() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair keys = g.generateKeyPair();
        assertThatThrownBy(() -> CertRequest.der(List.of(new CertRequest.NamePart("XYZ", "a")), keys))
            .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> CertRequest.der(List.of(new CertRequest.NamePart("C", "Ü")), keys))
            .isInstanceOf(GeneralSecurityException.class);
        assertThat(CertRequest.knows("ou")).isTrue();
        assertThat(CertRequest.knows("serialNumber")).isFalse();
    }
}
