package sa.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** Tests reading connection packages that FreeTAKServer made. */
class ConnectionPackageTest {

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = ConnectionPackageTest.class.getResourceAsStream("/vectors/connpkg/" + name)) {
            assertThat(in).as(name).isNotNull();
            return in.readAllBytes();
        }
    }

    private static byte[] zip(String name, String body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry(name));
            z.write(body.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        return out.toByteArray();
    }

    @Test
    void readsEveryPackageFreeTakServerMade() throws Exception {
        JsonObject root = JsonParser.parseString(new String(resource("connpkg.json"), StandardCharsets.UTF_8))
            .getAsJsonObject();
        int checked = 0;
        for (JsonElement el : root.getAsJsonArray("cases")) {
            JsonObject c = el.getAsJsonObject();
            List<ConnectionPackage.Server> servers = ConnectionPackage.read(resource(c.get("file").getAsString()));
            assertThat(servers).as(c.get("file").getAsString()).hasSize(1);
            ConnectionPackage.Server s = servers.getFirst();
            assertThat(s.description()).isEqualTo(c.get("description").getAsString());
            assertThat(s.host()).isEqualTo(c.get("host").getAsString());
            assertThat(s.port()).isEqualTo(c.get("port").getAsInt());
            assertThat(s.protocol()).isEqualTo(c.get("protocol").getAsString());
            assertThat(s.trustStoreName()).isEqualTo(c.get("trustStoreName").getAsString());
            assertThat(new String(s.trustStore(), StandardCharsets.UTF_8)).isEqualTo(c.get("trustStore").getAsString());
            assertThat(new String(s.trustStorePassword())).isEqualTo(c.get("trustStorePassword").getAsString());
            assertThat(s.clientCertName()).isEqualTo(c.get("clientCertName").getAsString());
            assertThat(new String(s.clientCert(), StandardCharsets.UTF_8)).isEqualTo(c.get("clientCert").getAsString());
            assertThat(new String(s.clientCertPassword())).isEqualTo(c.get("clientCertPassword").getAsString());
            assertThat(s.enroll()).isFalse();
            checked++;
        }
        assertThat(checked).isEqualTo(2);
    }

    @Test
    void filesThatAreNotConnectionPackagesGiveNoServers() throws Exception {
        assertThat(ConnectionPackage.read(zip("notes.txt", "hello"))).isEmpty();
        assertThat(ConnectionPackage.read(zip("x.pref", "<preferences><preference name=\"other\"/></preferences>")))
            .isEmpty();
        assertThatThrownBy(() -> ConnectionPackage.read(zip("x.pref", "<!DOCTYPE p [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
            + "<preferences><preference name=\"cot_streams\"><entry key=\"count\">1</entry>"
            + "<entry key=\"connectString0\">&e;:8089:ssl</entry></preference></preferences>")))
            .isInstanceOf(IOException.class);
    }

    @Test
    void aPackageCannotClaimMoreServersThanTheLimit() throws Exception {
        StringBuilder pref = new StringBuilder("<preferences><preference name=\"cot_streams\"><entry key=\"count\">100000</entry>");
        for (int i = 0; i < 40; i++) {
            pref.append("<entry key=\"connectString").append(i).append("\">h").append(i).append(":8089:ssl</entry>");
        }
        pref.append("</preference></preferences>");
        assertThat(ConnectionPackage.read(zip("x.pref", pref.toString()))).hasSize(32);
    }
}
