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

/** Saves the map's content as a project and handles New, Open, Save and Save As. */
public final class ProjectFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ProjectFiles.class);
    private static final String KEY = "project.file";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss");

    private final AppContext app;
    private final Settings settings;
    private final Timer saveSoon;
    private Path current;
    private String banner = "";
    private Integer bannerArgb;
    private java.util.function.BiConsumer<String, Integer> bannerShown = (t, c) -> {
    };
    // True while a project is loading, so it is not saved halfway.
    private boolean switching;
    private Consumer<String> nameShown = n -> { };

    ProjectFiles(AppContext app, Settings settings) {
        this.app = app;
        this.settings = settings;
        this.current = Path.of(settings.get(KEY, folder().resolve("Default." + Project.EXTENSION).toString()));
        saveSoon = new Timer(2000, e -> saveNow());
        saveSoon.setRepeats(false);
        // Contact moves do not trigger a save.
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

    /** Sets the callback that shows the project name. */
    public void onName(Consumer<String> shown) {
        nameShown = shown;
        shown.accept(name());
    }

    public String name() {
        String n = current.getFileName().toString();
        return n.endsWith("." + Project.EXTENSION) ? n.substring(0, n.length() - Project.EXTENSION.length() - 1) : n;
    }

    /** Loads the current project at startup. */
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
            Project.save(current, app.store, app.files, banner, bannerArgb);
        } catch (IOException e) {
            LOG.warn("could not save {}", current, e);
            app.notify("Could not save the project " + current + ": " + e.getMessage());
        }
    }

    /** Takes everything off the map except live contacts, including our own items, drawings and files. */
    public void clearMap() {
        boolean was = switching;
        switching = true;
        try {
            app.store.removeAll(app.store.all().stream().filter(i -> i.kind() != MapItem.Kind.CONTACT)
                .map(MapItem::uid).toList());
            app.drawings.clear();
            app.files.clear();
        } finally {
            switching = was;
        }
    }

    /** Saves the open project and starts an empty one. */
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

    // Swaps the map's items for another project's.
    private void switchTo(Path file, Project.Content content) {
        switching = true;
        try {
            clearMap();
            setBanner("", null);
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
        setBanner(c.banner(), c.bannerArgb());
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

    /** The folder that holds the projects. */
    public static Path folder() {
        return Product.dataDir().resolve("projects");
    }

    /** The open project's file. */
    public Path current() {
        return current;
    }

    public String banner() {
        return banner;
    }

    public Integer bannerArgb() {
        return bannerArgb;
    }

    /** Sets the banner shown across the top and bottom of every workspace, or clears it when the text is blank. */
    public void setBanner(String text, Integer argb) {
        banner = text == null ? "" : text.strip();
        bannerArgb = banner.isEmpty() ? null : argb;
        bannerShown.accept(banner, bannerArgb);
    }

    /** Sets what draws the banner, and draws the current one at once. */
    public void onBanner(java.util.function.BiConsumer<String, Integer> shown) {
        bannerShown = shown;
        shown.accept(banner, bannerArgb);
    }
}
