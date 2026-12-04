package sa.core.cot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** Tests writing and reading TAK data packages. */
class DataPackagesTest {

    private static final CotBuilders.Identity ME = new CotBuilders.Identity("ANDROID-me", "VIPER", "Cyan",
        "Team Member", "pc", "Linux", "TAS II", "test");
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    @Test
    void aPackageHasATakManifestAndOneCotFilePerItem() throws IOException {
        CotEvent a = CotBuilders.marker("m-1", "a-h-G", "Hostile 1", 38.9, -77.0, "", ME, NOW);
        CotEvent b = CotBuilders.marker("m/2", "a-f-G", "Friend <2>", 39.0, -77.1, "note", ME, NOW);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataPackages.write(out, "pkg-1", "Project & Co", List.of(a, b));

        List<String> names = new ArrayList<>();
        String manifest = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
                if (e.getName().equals(DataPackages.MANIFEST)) {
                    manifest = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertThat(names).containsExactly("MANIFEST/manifest.xml", "m-1/m-1.cot", "m_2/m_2.cot");
        assertThat(manifest).contains("<MissionPackageManifest version=\"2\">")
            .contains("<Parameter name=\"name\" value=\"Project &amp; Co\"/>")
            .contains("zipEntry=\"m-1/m-1.cot\"").contains("<Parameter name=\"uid\" value=\"m/2\"/>")
            .contains("<Parameter name=\"isCoT\" value=\"true\"/>");

        List<CotEvent> back = DataPackages.read(new ByteArrayInputStream(out.toByteArray()));
        assertThat(back).extracting(CotEvent::uid).containsExactly("m-1", "m/2");
        assertThat(back.get(1).callsign()).contains("Friend <2>");
        assertThat(back.get(0).lat()).isEqualTo(38.9);
    }

    @Test
    void entryNamesNeverStepOutOfThePackage() throws IOException {
        CotEvent dots = CotBuilders.marker("..", "a-h-G", "Dots", 38.9, -77.0, "", ME, NOW);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataPackages.write(out, "pkg-2", "Dots", List.of(dots));
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
            }
        }
        assertThat(names).noneMatch(n -> n.startsWith("..") || n.contains("/..") || n.contains("../"));
        assertThat(DataPackages.read(new ByteArrayInputStream(out.toByteArray()))).extracting(CotEvent::uid)
            .containsExactly("..");
        assertThat(DataPackages.entryName("")).isEqualTo("_");
    }

    @Test
    void largeAttachmentsDoNotStopTheItemsLoading(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
        throws IOException {
        java.nio.file.Path video = dir.resolve("clip.mp4");
        try (var w = java.nio.file.Files.newOutputStream(video)) {
            byte[] mb = new byte[1024 * 1024];
            for (int i = 0; i < 20; i++) {
                w.write(mb);
            }
        }
        CotEvent a = CotBuilders.marker("m-1", "a-h-G", "Hostile 1", 38.9, -77.0, "", ME, NOW);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataPackages.write(out, "pkg-3", "With video", List.of(a), List.of(video));
        assertThat(DataPackages.read(new ByteArrayInputStream(out.toByteArray()))).extracting(CotEvent::uid)
            .containsExactly("m-1");
    }

    @Test
    void aPackageWhoseCotFilesUnpackTooLargeIsRefused() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] mb = new byte[1024 * 1024];
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)) {
            for (int i = 0; i < 9; i++) {
                zip.putNextEntry(new ZipEntry("e" + i + "/e" + i + ".cot"));
                for (int j = 0; j < 15; j++) {
                    zip.write(mb);
                }
                zip.closeEntry();
            }
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> DataPackages.read(new ByteArrayInputStream(out.toByteArray())))
            .isInstanceOf(IOException.class).hasMessageContaining("add up to more than");
    }
}
