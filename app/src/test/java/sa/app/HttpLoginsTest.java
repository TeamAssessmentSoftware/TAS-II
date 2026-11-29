package sa.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.app.comms.HttpLogins;

class HttpLoginsTest {

    @TempDir
    Path tmp;

    @Test
    void savedLoginsSignInToTheirHostOnly() {
        Settings s = new Settings(tmp.resolve("settings.properties"));
        HttpLogins.add(s, "https://Maps.Example.com:8443/wms", "ops", "s3cret".toCharArray());
        assertThat(HttpLogins.list(s)).containsExactly(new HttpLogins.Login("maps.example.com", "ops"));
        String h = HttpLogins.header(s, "https://maps.example.com/tiles/{z}/{x}/{y}.png").orElseThrow();
        assertThat(new String(Base64.getDecoder().decode(h.substring(6)), StandardCharsets.UTF_8)).isEqualTo("ops:s3cret");
        assertThat(HttpLogins.header(s, "https://other.example.com/x")).isEmpty();
        HttpLogins.remove(s, "maps.example.com");
        assertThat(HttpLogins.list(s)).isEmpty();
        assertThat(HttpLogins.header(s, "https://maps.example.com/x")).isEmpty();
    }
}
