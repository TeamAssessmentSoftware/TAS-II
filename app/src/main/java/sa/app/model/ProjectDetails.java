package sa.app.model;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** A project's title, ID, description, dates, location and notes, kept in a file beside the project. */
public record ProjectDetails(String title, String id, String description, String start, String stop, String location,
                             String notes) {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public ProjectDetails {
        title = clean(title);
        id = clean(id);
        description = clean(description);
        start = clean(start);
        stop = clean(stop);
        location = clean(location);
        notes = notes == null ? "" : notes;
    }

    /** Details for a project that has none saved, titled after its file. */
    public static ProjectDetails empty(Path projectFile) {
        String n = projectFile.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return new ProjectDetails(dot > 0 ? n.substring(0, dot) : n, "", "", "", "", "", "");
    }

    /** The details file for a project file. */
    public static Path fileFor(Path projectFile) {
        String n = projectFile.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return projectFile.resolveSibling((dot > 0 ? n.substring(0, dot) : n) + ".details.json");
    }

    /** Reads a project's details, or empty details when there are none or they cannot be read. */
    public static ProjectDetails load(Path projectFile) {
        Path f = fileFor(projectFile);
        if (!Files.isRegularFile(f)) {
            return empty(projectFile);
        }
        try {
            ProjectDetails d = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), ProjectDetails.class);
            return d == null ? empty(projectFile) : new ProjectDetails(d.title(), d.id(), d.description(), d.start(),
                d.stop(), d.location(), d.notes());
        } catch (IOException | JsonParseException e) {
            return empty(projectFile);
        }
    }

    /** Writes the details through a temporary file so a crash never leaves half a file. */
    public void save(Path projectFile) throws IOException {
        Path f = fileFor(projectFile);
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, GSON.toJson(this), StandardCharsets.UTF_8);
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static String clean(String s) {
        return s == null ? "" : s.strip();
    }
}
