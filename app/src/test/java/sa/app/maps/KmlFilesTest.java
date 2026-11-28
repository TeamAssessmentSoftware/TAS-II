package sa.app.maps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import sa.app.model.MapItem;
import sa.core.cot.CotBuilders;
import sa.core.cot.TakGraphics;
import sa.core.geo.GeoPoint;
import sa.core.kml.Kml;

/**
 * Checks that KML import puts GDAL's reading of the shared sample file on the map unchanged, and that
 * export writes the same geometry back. Fixtures: core/src/test/resources/kml (tools/vectors/make_kml_vectors.sh).
 */
class KmlFilesTest {

    private static final Path DIR = Path.of("../core/src/test/resources/kml");
    private static final CotBuilders.Identity ME = new CotBuilders.Identity("ANDROID-test", "TEST", "Cyan", "Team Member",
        "TAS II", "test", "0.1", "Linux");

    private static List<MapItem> imported() throws IOException {
        return KmlFiles.toItems("t1", Kml.read(DIR.resolve("sample.kml")), ME, Instant.parse("2026-11-28T12:00:00Z"));
    }

    // GDAL's points for one expected.txt line, as lon,lat pairs
    private static List<double[]> gdalPoints(String field) {
        return java.util.Arrays.stream(field.split(" "))
            .map(p -> java.util.Arrays.stream(p.split(",")).mapToDouble(Double::parseDouble).toArray()).toList();
    }

    private static void samePoints(List<GeoPoint> got, List<double[]> want) {
        assertThat(got).hasSize(want.size());
        for (int k = 0; k < want.size(); k++) {
            assertThat(got.get(k).longitude()).isCloseTo(want.get(k)[0], within(1e-9));
            assertThat(got.get(k).latitude()).isCloseTo(want.get(k)[1], within(1e-9));
        }
    }

    @Test
    void importedItemsKeepWhatGdalReads() throws IOException {
        List<String> expected = Files.readAllLines(DIR.resolve("expected.txt"), StandardCharsets.UTF_8);
        List<MapItem> items = imported();
        assertThat(items).hasSize(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            String[] e = expected.get(i).split("\\|", -1);
            MapItem item = items.get(i);
            assertThat(item.title()).isEqualTo(e[1]);
            assertThat(item.origin()).isEqualTo(MapItem.Origin.FILE);
            assertThat(item.stale()).isNull();
            assertThat(item.uid()).startsWith("kml-t1-");
            assertThat(item.remarks()).doesNotContain("<");
            List<double[]> want = gdalPoints(e[4]);
            switch (e[3]) {
                case "POINT" -> {
                    assertThat(item.shape()).isEmpty();
                    samePoints(List.of(item.position()), want);
                }
                case "LINE" -> {
                    assertThat(item.shapeOrNull().kind()).isEqualTo(TakGraphics.ShapeKind.POLYLINE);
                    samePoints(item.shapeOrNull().lines().get(0), want);
                }
                case "POLYGON" -> {
                    assertThat(item.shapeOrNull().kind()).isEqualTo(TakGraphics.ShapeKind.POLYGON);
                    samePoints(item.shapeOrNull().lines().get(0), want);
                }
                default -> throw new AssertionError(e[3]);
            }
        }
    }

    @Test
    void exportWritesTheImportedGeometryBack() throws IOException {
        List<Kml.Feature> read = Kml.read(DIR.resolve("sample.kml"));
        List<Kml.Feature> back = Kml.parse(Kml.write("round trip", KmlFiles.toFeatures(imported()))
            .getBytes(StandardCharsets.UTF_8));
        assertThat(back).hasSize(read.size());
        for (int i = 0; i < read.size(); i++) {
            assertThat(back.get(i).name()).isEqualTo(read.get(i).name());
            assertThat(back.get(i).geometry()).isEqualTo(read.get(i).geometry());
            assertThat(back.get(i).folder()).isEqualTo("File Overlays");
            samePoints(back.get(i).points(), read.get(i).points().stream()
                .map(p -> new double[] {p.longitude(), p.latitude()}).toList());
        }
    }

    @Test
    void linuxFileManagerDropsGiveFilePaths(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        // GNOME Files and Dolphin offer text/uri-list with CRLF lines, percent-encoding and # comments
        java.awt.datatransfer.DataFlavor uris = new java.awt.datatransfer.DataFlavor("text/uri-list;class=java.lang.String");
        // absolute paths from a real folder, so the URIs round trip on Windows drives as well
        Path a = dir.resolve("My Maps").resolve("a.kml");
        Path b = dir.resolve("b.kmz");
        String list = "# dropped\r\n" + a.toUri() + "\r\n" + b.toUri() + "\r\n";
        java.awt.datatransfer.Transferable t = new java.awt.datatransfer.Transferable() {
            @Override
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() {
                return new java.awt.datatransfer.DataFlavor[] {uris};
            }

            @Override
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor f) {
                return uris.equals(f);
            }

            @Override
            public Object getTransferData(java.awt.datatransfer.DataFlavor f) {
                return list;
            }
        };
        assertThat(FileImport.dropped(t)).containsExactly(a, b);
    }

    @Test
    void descriptionsLoseTheirMarkup() {
        String html = "<div>Line one<br/>Line &amp; two</div><p>Three</p><!-- note -->";
        assertThat(KmlFiles.plainText(html)).doesNotContain("<", ">", "&amp;").contains("Line one", "Three");
        assertThat(KmlFiles.plainText(html).lines().count()).isGreaterThan(1);
    }
}
