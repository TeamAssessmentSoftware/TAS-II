package sa.app;

import java.awt.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.Timer;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.model.MapItem;
import sa.app.model.Project;

/**
 * Keeps the map's content across restarts and runs the application menu's New, Open, Save and Save As, as TAKX
 * does with projects. The current project saves itself two seconds after the last change and on Quit. EDT only.
 */
public final class ProjectFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ProjectFiles.class);
    private static final String KEY = "project.file";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss");

    private final AppContext app;
    private final Settings settings;
    private final Timer saveSoon;
    private Path current;
    // set while a project is put on or taken off the map, so that work is not saved over the file midway
    private boolean switching;
    private Consumer<String> nameShown = n -> { };

    ProjectFiles(AppContext app, Settings settings) {
        this.app = app;
        this.settings = settings;
        this.current = Path.of(settings.get(KEY, folder().resolve("Default." + Project.EXTENSION).toString()));
        saveSoon = new Timer(2000, e -> saveNow());
        saveSoon.setRepeats(false);
        // contacts moving are not kept, so they never trigger a save
        app.store.addListener((item, removed) -> {
            if (!switching && (item == null || Project.keeps(item))) {
                saveSoon.restart();
            }
        });
        app.files.addListener(() -> {
            if (!switching) {
                saveSoon.restart();
            }
        });
    }

    /** The window title shows the project's name; MainFrame passes how. */
    public void onName(Consumer<String> shown) {
        nameShown = shown;
        shown.accept(name());
    }

    public String name() {
        String n = current.getFileName().toString();
        return n.endsWith("." + Project.EXTENSION) ? n.substring(0, n.length() - Project.EXTENSION.length() - 1) : n;
    }

    /** Puts the current project back on the map at start; a missing file is a new project. */
    public void loadCurrent() {
        if (!Files.exists(current)) {
            return;
        }
        try {
            apply(Project.read(current, app.self.uid()));
        } catch (IOException e) {
            LOG.warn("could not open {}", current, e);
            app.notify("Could not open the project " + current + ": " + e.getMessage());
        }
    }

    public void saveNow() {
        saveSoon.stop();
        try {
            Project.save(current, app.store, app.files);
        } catch (IOException e) {
            LOG.warn("could not save {}", current, e);
            app.notify("Could not save the project " + current + ": " + e.getMessage());
        }
    }

    /** New: saves what is open, clears the map's kept items and starts an empty project beside the others. */
    public void newProject(Component parent) {
        if (JOptionPane.showConfirmDialog(parent, "Start a new, empty project? " + name() + " stays saved as it is.",
            "New Project", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        saveNow();
        switchTo(folder().resolve("Project " + STAMP.format(LocalDateTime.now()) + "." + Project.EXTENSION), null);
    }

    public void open(Component parent) {
        JFileChooser fc = chooser("Open Project");
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = fc.getSelectedFile().toPath();
        Project.Content content;
        try {
            content = Project.read(file, app.self.uid());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(parent, "Could not open " + file + ": " + e.getMessage(), "Open Project",
                JOptionPane.WARNING_MESSAGE);
            return;
        }
        saveNow();
        switchTo(file, content);
    }

    public void save() {
        saveNow();
        app.notify("Saved the project to " + current);
    }

    public void saveAs(Component parent) {
        JFileChooser fc = chooser("Save Project As");
        fc.setSelectedFile(current.toFile());
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = fc.getSelectedFile().toPath();
        if (!file.getFileName().toString().endsWith("." + Project.EXTENSION)) {
            file = file.resolveSibling(file.getFileName() + "." + Project.EXTENSION);
        }
        if (!file.equals(current) && Files.exists(file) && JOptionPane.showConfirmDialog(parent,
            file.getFileName() + " exists. Replace it?", "Save Project As", JOptionPane.OK_CANCEL_OPTION)
            != JOptionPane.OK_OPTION) {
            return;
        }
        current = file;
        settings.set(KEY, file.toString());
        nameShown.accept(name());
        save();
    }

    // takes the kept items off the map, puts the new project's on and makes it current
    private void switchTo(Path file, Project.Content content) {
        switching = true;
        try {
            List<String> kept = app.store.all().stream().filter(Project::keeps).map(MapItem::uid).toList();
            app.store.removeAll(kept);
            app.files.clear();
            if (content != null) {
                apply(content);
            }
        } finally {
            switching = false;
        }
        current = file;
        settings.set(KEY, file.toString());
        nameShown.accept(name());
        saveNow();
    }

    private void apply(Project.Content c) {
        boolean was = switching;
        switching = true;
        try {
            app.store.putAll(c.items());
            c.hidden().forEach(uid -> app.store.setHidden(uid, true));
            c.overlays().forEach(app.files::add);
        } finally {
            switching = was;
        }
    }

    private static JFileChooser chooser(String title) {
        JFileChooser fc = new JFileChooser(folder().toFile());
        fc.setDialogTitle(title);
        fc.setFileFilter(new FileNameExtensionFilter(Product.NAME + " projects (." + Project.EXTENSION + ")",
            Project.EXTENSION));
        return fc;
    }

    private static Path folder() {
        return Product.dataDir().resolve("projects");
    }
}
