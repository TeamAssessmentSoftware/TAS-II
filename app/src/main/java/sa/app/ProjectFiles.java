package sa.app;

import java.awt.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.JOptionPane;
import javax.swing.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sa.app.model.MapItem;
import sa.app.model.Project;
import sa.app.model.ProjectDetails;

/** Saves the map's content as a project and handles New, Open, Save and Save As. */
public final class ProjectFiles {

    private static final Logger LOG = LoggerFactory.getLogger(ProjectFiles.class);
    private static final String KEY = "project.file";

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
    private final java.util.List<Consumer<String>> nameShown = new java.util.concurrent.CopyOnWriteArrayList<>();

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

    /** Adds a callback told the project name now and whenever it changes. */
    public void onName(Consumer<String> shown) {
        nameShown.add(shown);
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

    /** Asks for the new project's details, saves the open project and starts the new one empty. */
    public void newProject(Component parent) {
        javax.swing.JTextField title = new javax.swing.JTextField(22);
        javax.swing.JTextField id = new javax.swing.JTextField(java.util.UUID.randomUUID().toString().substring(0, 8)
            .toUpperCase(java.util.Locale.ROOT), 22);
        javax.swing.JTextField description = new javax.swing.JTextField(22);
        javax.swing.JTextField start = new javax.swing.JTextField(java.time.LocalDate.now().toString(), 22);
        javax.swing.JTextField stop = new javax.swing.JTextField(22);
        sa.app.ui.PaneKit.focusWhenShown(title);
        javax.swing.JPanel form = sa.app.ui.PaneKit.column();
        for (Object[] row : new Object[][] {{"Title", title}, {"Project ID", id}, {"Description", description},
            {"Start date", start}, {"Stop date", stop}}) {
            form.add(sa.app.ui.PaneKit.stretch(new javax.swing.JLabel((String) row[0]),
                new javax.swing.JComponent[] {(javax.swing.JComponent) row[1]}));
        }
        form.add(sa.app.ui.PaneKit.hint(name() + " stays saved as it is."));
        while (JOptionPane.showConfirmDialog(parent, form, "Create New", JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            if (title.getText().isBlank()) {
                JOptionPane.showMessageDialog(parent, "Enter a title.", "Create New", JOptionPane.WARNING_MESSAGE);
                continue;
            }
            saveNow();
            snapshot();
            Path file = freeFile(title.getText());
            ProjectDetails d = new ProjectDetails(title.getText(), id.getText(), description.getText(), start.getText(),
                stop.getText(), "", "");
            switchTo(file, null);
            setDetails(d);
            return;
        }
    }

    /** Opens the Project Explorer to pick a project to open. */
    public void open(Component parent) {
        Path file = sa.app.dialogs.ProjectExplorer.pick(parent, this);
        if (file == null || file.equals(current)) {
            return;
        }
        Project.Content content;
        try {
            content = Project.read(file, app.self.uid());
        } catch (IOException e) {
            JOptionPane.showMessageDialog(parent, "Could not open " + file + ": " + e.getMessage(), "Open Project",
                JOptionPane.WARNING_MESSAGE);
            return;
        }
        saveNow();
        snapshot();
        switchTo(file, content);
    }

    public void save() {
        saveNow();
        snapshot();
        app.notify("Saved the project to " + current);
    }

    /** Saves the project under a new name in the projects folder. */
    public void saveAs(Component parent) {
        String name = (String) JOptionPane.showInputDialog(parent, "Project name", "Save As",
            JOptionPane.PLAIN_MESSAGE, null, null, details().title());
        if (name == null || name.isBlank()) {
            return;
        }
        Path file = folder().resolve(safe(name) + "." + Project.EXTENSION);
        if (!file.equals(current) && Files.exists(file) && JOptionPane.showConfirmDialog(parent,
            name.strip() + " exists. Replace it?", "Save As", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        ProjectDetails d = details();
        current = file;
        settings.set(KEY, file.toString());
        setDetails(new ProjectDetails(name, d.id(), d.description(), d.start(), d.stop(), d.location(), d.notes()));
        nameShown.forEach(c -> c.accept(name()));
        save();
    }

    /** The open project's details. */
    public ProjectDetails details() {
        return ProjectDetails.load(current);
    }

    /** Saves the open project's details. */
    public void setDetails(ProjectDetails d) {
        try {
            d.save(current);
        } catch (IOException e) {
            app.notify("Could not save the project details: " + e.getMessage());
        }
    }

    /** The picture of the map saved beside a project file. */
    public static Path snapshotFor(Path projectFile) {
        String n = projectFile.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return projectFile.resolveSibling((dot > 0 ? n.substring(0, dot) : n) + ".snapshot.png");
    }

    // Saves a small picture of the focused globe beside the project for the Project Explorer.
    private void snapshot() {
        sa.app.globe.GlobePane g = app.activeGlobe();
        java.awt.image.BufferedImage img = g == null ? null : g.mapShot().map(sa.app.globe.GlobePane.MapShot::image)
            .orElse(null);
        if (img == null) {
            return;
        }
        int w = 320;
        int h = Math.max(1, img.getHeight() * w / Math.max(1, img.getWidth()));
        java.awt.image.BufferedImage small = new java.awt.image.BufferedImage(w, h,
            java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D gr = small.createGraphics();
        gr.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
            java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        gr.drawImage(img, 0, 0, w, h, null);
        gr.dispose();
        try {
            Files.createDirectories(current.getParent());
            javax.imageio.ImageIO.write(small, "png", snapshotFor(current).toFile());
        } catch (IOException e) {
            LOG.warn("Could not save the project snapshot: {}", e.getMessage());
        }
    }

    // A file in the projects folder named after a title that no other project uses.
    private static Path freeFile(String title) {
        Path file = folder().resolve(safe(title) + "." + Project.EXTENSION);
        for (int i = 2; Files.exists(file); i++) {
            file = folder().resolve(safe(title) + " " + i + "." + Project.EXTENSION);
        }
        return file;
    }

    private static String safe(String name) {
        String s = name.strip().replaceAll("[\\\\/:*?\"<>|]", "_");
        return s.isEmpty() ? "Project" : s;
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
        nameShown.forEach(c -> c.accept(name()));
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
