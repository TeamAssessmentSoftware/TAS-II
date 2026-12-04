package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.core.dted.Dted;

/** Tests loading DTED models and looking heights up across them, with the cells GDAL wrote for core's tests. */
class ElevationFilesTest {

    private static final Path CELLS = Path.of("../core/src/test/resources/dted");

    @Test
    void aFolderLoadsAsOneModelAndAnswersInsideItsCells() throws IOException {
        ElevationFiles files = new ElevationFiles();
        assertThat(files.load(CELLS)).isEqualTo(2);
        assertThat(files.models()).hasSize(1);
        Dted.Cell virginia = Dted.read(CELLS.resolve("n38w078.dt0"));
        assertThat(files.height(38.0, -78.0)).isEqualTo(virginia.post(0, 0));
        assertThat(files.height(39.0, -77.0)).isEqualTo(virginia.post(120, 120));
        assertThat(files.height(38.5, -77.5)).isEqualTo(virginia.height(38.5, -77.5));
        assertThat(files.height(45.0, -78.0)).isNaN();
        assertThat(files.covers(-78, 38, -77.2, 38.9)).isTrue();
        assertThat(files.covers(-79, 38, -77.2, 38.9)).isFalse();
        assertThat(files.covers(-1e300, -1e300, 1e300, 1e300)).as("a box past the globe is checked within it").isFalse();
        assertThat(files.covers(Double.NaN, Double.NaN, Double.NaN, Double.NaN)).isFalse();
        files.unload(files.models().get(0));
        assertThat(files.isEmpty()).isTrue();
        assertThat(files.height(38.5, -77.5)).isNaN();
    }

    @Test
    void aFolderWithoutDtedIsRefused(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("notes.txt"), "nothing here");
        assertThatThrownBy(() -> new ElevationFiles().load(dir)).isInstanceOf(IOException.class);
    }
}
