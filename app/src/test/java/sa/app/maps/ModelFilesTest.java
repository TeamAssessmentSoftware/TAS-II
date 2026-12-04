package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.core.geo.Ecef;
import sa.core.geo.GeoPoint;

/** Checks models open from folders, zips and OBJ files, convert once into the cache, and are placed by their bounds. */
class ModelFilesTest {

    private static final Path PIX4D = Path.of("src/test/resources/model/pix4d");

    @Test
    void anObjFolderConvertsOnceAndServesItsTileset(@TempDir Path dir) throws Exception {
        Path copy = dir.resolve("site");
        Files.createDirectories(copy);
        try (var files = Files.list(PIX4D)) {
            for (Path f : files.toList()) {
                Files.copy(f, copy.resolve(f.getFileName()));
            }
        }
        Path cache = dir.resolve("cache");
        ModelFiles.Model m = ModelFiles.open(copy, cache);
        assertThat(m.tileset()).isEqualTo("tileset.json");
        assertThat(m.files().read("model.glb")).isNotEmpty();
        assertThat(m.files().read("../site/box.obj")).as("nothing outside the served folder").isNull();
        assertThat(m.center().latitude()).isCloseTo(38.89, within(0.02));
        assertThat(m.center().longitude()).isCloseTo(-77.02, within(0.02));
        assertThat(m.radius()).isBetween(25.0, 60.0);
        Path glb;
        try (var made = Files.walk(cache)) {
            glb = made.filter(p -> p.getFileName().toString().equals("model.glb")).findFirst().orElseThrow();
        }
        FileTime first = Files.getLastModifiedTime(glb);
        ModelFiles.open(copy, cache);
        assertThat(Files.getLastModifiedTime(glb)).as("opened again from the cache").isEqualTo(first);
        Files.writeString(copy.resolve("box.obj"), Files.readString(copy.resolve("box.obj")) + "\n# changed\n");
        Files.setLastModifiedTime(copy.resolve("box.obj"), FileTime.fromMillis(first.toMillis() + 5000));
        ModelFiles.open(copy, cache);
        try (var made = Files.walk(cache)) {
            assertThat(made.filter(p -> p.getFileName().toString().equals("model.glb")).count())
                .as("a changed model is converted again").isEqualTo(2);
        }
    }

    @Test
    void aTiledExportBecomesOneTilePerObj(@TempDir Path dir) throws Exception {
        Path cc = Path.of("src/test/resources/model/cc");
        Path copy = dir.resolve("cc");
        Files.createDirectories(copy.resolve("Data/Tile_000"));
        Files.createDirectories(copy.resolve("Data/Tile_001"));
        Files.copy(cc.resolve("metadata.xml"), copy.resolve("metadata.xml"));
        for (String f : new String[] {"Tile_000.obj", "Tile_000.mtl", "walls.png"}) {
            Files.copy(cc.resolve("Data/Tile_000").resolve(f), copy.resolve("Data/Tile_000").resolve(f));
            String moved = f.replace("000", "001");
            Files.copy(cc.resolve("Data/Tile_000").resolve(f), copy.resolve("Data/Tile_001").resolve(moved));
        }
        // The second tile sits 60 meters east of the first.
        Path second = copy.resolve("Data/Tile_001/Tile_001.obj");
        StringBuilder shifted = new StringBuilder();
        for (String line : Files.readAllLines(second)) {
            if (line.startsWith("v ")) {
                String[] p = line.split(" ");
                line = "v " + (Double.parseDouble(p[1]) + 60) + " " + p[2] + " " + p[3];
            }
            shifted.append(line.replace("Tile_000.mtl", "Tile_001.mtl")).append('\n');
        }
        Files.writeString(second, shifted);
        ModelFiles.Model m = ModelFiles.open(copy, dir.resolve("cache"));
        var root = JsonParser.parseString(new String(m.files().read("tileset.json"))).getAsJsonObject()
            .getAsJsonObject("root");
        assertThat(root.getAsJsonArray("children")).hasSize(2);
        assertThat(m.files().read("tile_0.glb")).isNotEmpty();
        assertThat(m.files().read("tile_1.glb")).isNotEmpty();
        assertThat(m.center().latitude()).isCloseTo(38.8895, within(0.002));
        assertThat(m.center().longitude()).isCloseTo(-77.0353, within(0.002));
        assertThat(m.radius()).isGreaterThan(60);
    }

    @Test
    void aZippedTilesetIsServedFromInsideTheZip(@TempDir Path dir) throws Exception {
        ModelFiles.Model converted = ModelFiles.open(PIX4D.resolve("box.obj"), dir.resolve("cache"));
        Path zip = dir.resolve("site.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (String name : new String[] {"tileset.json", "model.glb"}) {
                out.putNextEntry(new ZipEntry("export/site/" + name));
                out.write(converted.files().read(name));
                out.closeEntry();
            }
            out.putNextEntry(new ZipEntry("export/secret.txt"));
            out.write(1);
            out.closeEntry();
        }
        ModelFiles.Model m = ModelFiles.open(zip, dir.resolve("cache"));
        try {
            assertThat(m.files().read("tileset.json")).isEqualTo(converted.files().read("tileset.json"));
            assertThat(m.files().read("model.glb")).isNotEmpty();
            assertThat(m.files().read("../secret.txt")).as("nothing outside the tileset's folder").isNull();
            assertThat(m.center().latitude()).isCloseTo(converted.center().latitude(), within(1e-9));
        } finally {
            m.open().close();
        }
    }

    @Test
    void tilesetsArePlacedByTheirRootVolume() throws IOException {
        double[] region = ModelFiles.place(JsonParser.parseString("{\"root\":{\"boundingVolume\":{\"region\":["
            + "-1.3445,0.6786,-1.3443,0.6788,0,50]}}}").getAsJsonObject());
        assertThat(region[0]).isCloseTo(Math.toDegrees(0.6787), within(1e-9));
        assertThat(region[1]).isCloseTo(Math.toDegrees(-1.3444), within(1e-9));
        double[] e = Ecef.fromGeodetic(GeoPoint.of(-33.86, 151.21).withHeight(20));
        double[] sphere = ModelFiles.place(JsonParser.parseString("{\"root\":{\"transform\":[1,0,0,0,0,1,0,0,0,0,1,0,"
            + e[0] + "," + e[1] + "," + e[2] + ",1],\"boundingVolume\":{\"sphere\":[0,0,0,75]}}}").getAsJsonObject());
        assertThat(sphere[0]).isCloseTo(-33.86, within(1e-6));
        assertThat(sphere[1]).isCloseTo(151.21, within(1e-6));
        assertThat(sphere[2]).isEqualTo(75);
        assertThatThrownBy(() -> ModelFiles.place(JsonParser.parseString("{\"root\":{\"boundingVolume\":{\"box\":"
            + "[0,0,0,10,0,0,0,10,0,0,0,10]}}}").getAsJsonObject())).hasMessageContaining("not placed on the earth");
    }

    @Test
    void otherFilesAreRefused(@TempDir Path dir) throws IOException {
        Path txt = dir.resolve("notes.txt");
        try (OutputStream o = Files.newOutputStream(txt)) {
            o.write(1);
        }
        assertThatThrownBy(() -> ModelFiles.open(txt, dir)).hasMessageContaining("not a 3D Tiles tileset or an OBJ");
        assertThatThrownBy(() -> ModelFiles.open(dir, dir)).hasMessageContaining("no tileset.json or .obj");
    }
}
