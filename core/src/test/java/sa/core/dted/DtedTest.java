package sa.core.dted;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.core.Vectors;

/** Checks the DTED reader against cells GDAL wrote and GDAL's own reading of them. */
class DtedTest {

    private static Path file(String name) throws URISyntaxException {
        return Path.of(DtedTest.class.getResource("/dted/" + name).toURI());
    }

    @Test
    void postsReadAsGdalReadsThem() throws Exception {
        for (JsonElement el : Vectors.load("../dted/dted.json").getAsJsonArray("cells")) {
            JsonObject c = el.getAsJsonObject();
            Dted.Cell cell = Dted.read(file(c.get("file").getAsString()));
            assertThat(cell.south()).isEqualTo(c.get("lat").getAsDouble());
            assertThat(cell.west()).isEqualTo(c.get("lon").getAsDouble());
            assertThat(cell.columns()).isEqualTo(c.get("columns").getAsInt());
            assertThat(cell.rows()).isEqualTo(c.get("rows").getAsInt());
            assertThat(cell.lonStep() * 3600).isCloseTo(c.get("lonStepSeconds").getAsDouble(), within(1e-9));
            assertThat(cell.level()).isZero();
            for (JsonElement s : c.getAsJsonArray("samples")) {
                JsonObject p = s.getAsJsonObject();
                String what = c.get("file").getAsString() + " " + p;
                assertThat(cell.post(p.get("col").getAsInt(), p.get("row").getAsInt())).as(what)
                    .isEqualTo(p.get("gdal").getAsDouble());
                assertThat(cell.height(p.get("lat").getAsDouble(), p.get("lon").getAsDouble())).as(what)
                    .isCloseTo(p.get("gdal").getAsDouble(), within(1e-6));
            }
        }
    }

    @Test
    void betweenPostsTheHeightBlendsTheFourAround() throws Exception {
        Dted.Cell cell = Dted.read(file("n38w078.dt0"));
        double lat = 38 + 0.5 * 30 / 3600.0;
        double lon = -78 + 0.5 * 30 / 3600.0;
        double mean = (cell.post(0, 0) + cell.post(1, 0) + cell.post(0, 1) + cell.post(1, 1)) / 4;
        assertThat(cell.height(lat, lon)).isCloseTo(mean, within(1e-9));
        assertThat(cell.height(37.5, -78)).isNaN();
    }

    @Test
    void aFileThatIsNotDtedIsRefused(@TempDir Path dir) throws IOException {
        Path junk = Files.write(dir.resolve("junk.dt1"), new byte[5000]);
        assertThatThrownBy(() -> Dted.read(junk)).isInstanceOf(IOException.class);
    }

    @Test
    void anglesReadInEveryHemisphere() {
        assertThat(Dted.angle("0780000W")).isEqualTo(-78.0);
        assertThat(Dted.angle("380000N")).isEqualTo(38.0);
        assertThat(Dted.angle("0103030E")).isCloseTo(10.508333333, within(1e-8));
        assertThat(Dted.angle("123000S")).isEqualTo(-12.5);
    }
}
