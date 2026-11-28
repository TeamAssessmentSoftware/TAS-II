package sa.core.kml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks the KML reader against GDAL's reading of the same file (tools/vectors/make_kml_vectors.sh). */
class KmlTest {

    private static Path resource(String name, Path dir) throws IOException {
        try (InputStream in = KmlTest.class.getResourceAsStream("/kml/" + name)) {
            Path p = dir.resolve(name);
            Files.write(p, in.readAllBytes());
            return p;
        }
    }

    private static void matchesGdal(List<Kml.Feature> got) throws IOException {
        List<String> expected;
        try (InputStream in = KmlTest.class.getResourceAsStream("/kml/expected.txt")) {
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        assertThat(got).hasSize(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            String[] e = expected.get(i).split("\\|", -1);
            Kml.Feature f = got.get(i);
            assertThat(f.folder()).isEqualTo(e[0]);
            assertThat(f.name()).isEqualTo(e[1]);
            assertThat(f.description()).isEqualTo(e[2]);
            assertThat(f.geometry().name()).isEqualTo(e[3]);
            String[] pts = e[4].split(" ");
            assertThat(f.points()).hasSize(pts.length);
            for (int k = 0; k < pts.length; k++) {
                String[] ll = pts[k].split(",");
                assertThat(f.points().get(k).longitude()).isCloseTo(Double.parseDouble(ll[0]), within(1e-12));
                assertThat(f.points().get(k).latitude()).isCloseTo(Double.parseDouble(ll[1]), within(1e-12));
            }
        }
    }

    @Test
    void kmlReadsAsGdalReadsIt(@TempDir Path dir) throws IOException {
        matchesGdal(Kml.read(resource("sample.kml", dir)));
    }

    @Test
    void kmzReadsLikeItsKml(@TempDir Path dir) throws IOException {
        matchesGdal(Kml.read(resource("sample.kmz", dir)));
    }

    @Test
    void stylesFollowStyleUrlStyleMapAndInlineStyle(@TempDir Path dir) throws IOException {
        List<Kml.Feature> f = Kml.read(resource("sample.kml", dir));
        // KML writes colours aabbggrr: ff00ffff is opaque yellow, ff0000ff opaque red, ffff0000 opaque blue
        assertThat(f.get(0).style().iconArgb()).isEqualTo(0xFFFFFF00);
        assertThat(f.get(1).style().lineArgb()).isEqualTo(0xFFFF0000);
        assertThat(f.get(2).style().fillArgb()).isEqualTo(0x7F00FF00);
        assertThat(f.get(3).style().lineArgb()).isEqualTo(0xFF0000FF);
    }

    @Test
    void whatWeWriteReadsBackTheSame(@TempDir Path dir) throws IOException {
        List<Kml.Feature> f = Kml.read(resource("sample.kml", dir));
        Path out = dir.resolve("out.kmz");
        Files.write(out, Kml.writeKmz("round trip", f));
        List<Kml.Feature> back = Kml.read(out);
        assertThat(back).hasSize(f.size());
        for (int i = 0; i < f.size(); i++) {
            assertThat(back.get(i).name()).isEqualTo(f.get(i).name());
            assertThat(back.get(i).geometry()).isEqualTo(f.get(i).geometry());
            assertThat(back.get(i).style()).isEqualTo(f.get(i).style());
            assertThat(back.get(i).points().get(0).latitude()).isEqualTo(f.get(i).points().get(0).latitude());
        }
    }

    @Test
    void externalEntitiesAreNotRead() {
        byte[] evil = ("<?xml version=\"1.0\"?><!DOCTYPE k [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
            + "<kml><Placemark><name>&x;</name><Point><coordinates>1,2</coordinates></Point></Placemark></kml>")
            .getBytes(StandardCharsets.UTF_8);
        try {
            List<Kml.Feature> f = Kml.parse(evil);
            assertThat(f).allSatisfy(x -> assertThat(x.name()).doesNotContain("root:"));
        } catch (IOException refused) {
            // refusing the file outright is fine too
        }
    }
}
