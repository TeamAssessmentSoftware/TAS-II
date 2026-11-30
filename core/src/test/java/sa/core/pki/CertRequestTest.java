package sa.core.pki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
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
            KeyFactory rsa = KeyFactory.getInstance("RSA");
            KeyPair keys = new KeyPair(
                rsa.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(c.get("publicKey").getAsString()))),
                rsa.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(c.get("privateKey").getAsString()))));
            List<CertRequest.NamePart> subject = new ArrayList<>();
            for (JsonElement p : c.getAsJsonArray("subject")) {
                subject.add(new CertRequest.NamePart(p.getAsJsonArray().get(0).getAsString(),
                    p.getAsJsonArray().get(1).getAsString()));
            }
            byte[] expected = Base64.getDecoder().decode(c.get("csr").getAsString());
            assertThat(CertRequest.der(subject, keys)).as("request for %s", subject).isEqualTo(expected);
            assertThat(Base64.getMimeDecoder().decode(CertRequest.base64(subject, keys))).isEqualTo(expected);
            checked++;
        }
        assertThat(checked).isEqualTo(5);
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
