package sa.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sa.app.model.Attachments;
import sa.core.cot.DataPackages;

class AttachmentsTest {

    @TempDir
    Path tmp;

    @Test
    void addsUnderFreeNamesAndListsByType() throws Exception {
        Path src = Files.writeString(tmp.resolve("photo.JPG"), "x");
        Path folder = Attachments.folderFor(tmp.resolve("Default.tas2"));
        Attachments.add(folder, src);
        Path second = Attachments.add(folder, src);
        assertThat(second.getFileName().toString()).isEqualTo("photo (2).JPG");
        assertThat(folder.getFileName().toString()).isEqualTo("Default.files");
        List<Attachments.Attachment> all = Attachments.list(folder);
        assertThat(all).hasSize(2).allMatch(a -> a.type() == Attachments.Type.PHOTO);
        assertThat(Attachments.typeOf("clip.mp4")).isEqualTo(Attachments.Type.VIDEO);
        assertThat(Attachments.typeOf("notes.txt")).isEqualTo(Attachments.Type.FILE);
    }

    @Test
    void renameStaysInTheFolder() throws Exception {
        Path f = Files.writeString(tmp.resolve("a.txt"), "x");
        assertThatThrownBy(() -> Attachments.rename(f, "../b.txt")).hasMessageContaining("without folders");
        assertThat(Attachments.rename(f, "b.txt")).isEqualTo(tmp.resolve("b.txt"));
    }

    @Test
    void packagesCarryTheFilesTheManifestLists() throws Exception {
        Path f = Files.writeString(tmp.resolve("clip.mp4"), "video");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataPackages.write(out, "uid-1", "Clip", List.of(), List.of(f));
        List<String> names = new ArrayList<>();
        String manifest = "";
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
                if (e.getName().equals(DataPackages.MANIFEST)) {
                    manifest = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        assertThat(names).contains(DataPackages.MANIFEST, "files/clip.mp4");
        assertThat(manifest).contains("zipEntry=\"files/clip.mp4\"");
    }
}
