package sa.app.model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** Files kept with a project in a folder beside the project file. */
public final class Attachments {

    /** What kind of file an attachment is, by its extension. */
    public enum Type { PHOTO, VIDEO, AUDIO, FILE }

    /** One attached file. */
    public record Attachment(Path path, Type type, long size, java.time.Instant modified) {
        public String name() {
            return path.getFileName().toString();
        }
    }

    private static final Set<String> PHOTO = Set.of("jpg", "jpeg", "png", "gif", "bmp", "tif", "tiff", "heic", "webp");
    private static final Set<String> VIDEO = Set.of("mp4", "mov", "avi", "mkv", "webm", "m4v", "ts", "mpg", "mpeg");
    private static final Set<String> AUDIO = Set.of("mp3", "wav", "m4a", "aac", "ogg", "flac", "amr", "3gp");

    private Attachments() {
    }

    /** The attachments folder for a project file. */
    public static Path folderFor(Path projectFile) {
        String n = projectFile.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return projectFile.resolveSibling((dot > 0 ? n.substring(0, dot) : n) + ".files");
    }

    public static Type typeOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return PHOTO.contains(ext) ? Type.PHOTO : VIDEO.contains(ext) ? Type.VIDEO
            : AUDIO.contains(ext) ? Type.AUDIO : Type.FILE;
    }

    /** Lists a folder's files by name, or nothing when the folder does not exist yet. */
    public static List<Attachment> list(Path folder) throws IOException {
        List<Attachment> out = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return out;
        }
        try (Stream<Path> s = Files.list(folder)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                out.add(new Attachment(p, typeOf(p.getFileName().toString()), Files.size(p),
                    Files.getLastModifiedTime(p).toInstant()));
            }
        }
        return out;
    }

    /** Copies a file into the folder under a name no other attachment has. */
    public static Path add(Path folder, Path source) throws IOException {
        Files.createDirectories(folder);
        String name = source.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        Path target = folder.resolve(name);
        for (int i = 2; Files.exists(target); i++) {
            target = folder.resolve(stem + " (" + i + ")" + ext);
        }
        return Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
    }

    /** Renames an attachment within its folder, refusing names that leave it or already exist. */
    public static Path rename(Path file, String newName) throws IOException {
        String clean = newName == null ? "" : newName.strip();
        if (clean.isEmpty() || clean.contains("/") || clean.contains("\\") || clean.equals(".") || clean.equals("..")) {
            throw new IOException("Enter a file name without folders");
        }
        Path target = file.resolveSibling(clean);
        if (Files.exists(target)) {
            throw new IOException(clean + " already exists");
        }
        return Files.move(file, target);
    }
}
