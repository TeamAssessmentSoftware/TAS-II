package sa.app.dialogs;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.ProjectFiles;
import sa.app.model.MapItem;
import sa.app.model.Project;
import sa.app.ui.PaneKit;
import sa.core.cot.CotEvent;
import sa.core.cot.DataPackages;
import sa.core.cot.RangeFans;

/** The application menu's Package, Project Cleaner, Project Settings and Plugin Preferences windows. */
public final class ProjectDialogs {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    /** A banner color offered in Project Settings. */
    private record Marking(String name, Color color) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static final List<Marking> MARKINGS = List.of(new Marking("Green", new Color(0x007A33)),
        new Marking("Purple", new Color(0x502B85)), new Marking("Blue", new Color(0x0033A0)),
        new Marking("Red", new Color(0xC8102E)), new Marking("Orange", new Color(0xFF8C00)),
        new Marking("Yellow", new Color(0xFCE83A)), new Marking("Custom...", null));

    private ProjectDialogs() {
    }

    /** Saves the project's own and imported items as a TAK data package that ATAK, WinTAK and TAKX can import. */
    public static void exportPackage(Component parent, AppContext app) {
        List<CotEvent> events = app.store.all().stream()
            .filter(i -> Project.keeps(i) && !RangeFans.isFan(i.lastEvent()))
            .map(MapItem::lastEvent).toList();
        if (events.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "There is nothing of yours on the map to package yet.", "Package",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Package");
        fc.setFileFilter(new FileNameExtensionFilter("TAK data packages (.zip)", "zip"));
        fc.setSelectedFile(new java.io.File(app.projects.name() + ".zip"));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path file = fc.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            file = file.resolveSibling(file.getFileName() + ".zip");
        }
        try (OutputStream out = Files.newOutputStream(file)) {
            DataPackages.write(out, UUID.randomUUID().toString(), app.projects.name(), events);
            app.notify("Packaged " + events.size() + " item" + (events.size() == 1 ? "" : "s") + " to " + file);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(parent, "Could not write " + file + ": " + e.getMessage(), "Package",
                JOptionPane.WARNING_MESSAGE);
        }
    }

    /** Lists the saved projects so older ones can be archived as zip files or deleted. */
    public static void cleaner(Component parent, AppContext app) {
        Path folder = ProjectFiles.folder();
        DefaultTableModel model = new DefaultTableModel(new String[] {"Project", "Last Changed (UTC)", "Size"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        List<Path> files = new ArrayList<>();
        Runnable reload = () -> {
            model.setRowCount(0);
            files.clear();
            try (Stream<Path> s = Files.list(folder)) {
                s.filter(f -> f.getFileName().toString().endsWith("." + Project.EXTENSION)).sorted().forEach(files::add);
            } catch (IOException e) {
                // An empty or missing folder lists nothing.
            }
            for (Path f : files) {
                try {
                    BasicFileAttributes a = Files.readAttributes(f, BasicFileAttributes.class);
                    String name = f.getFileName().toString().replaceFirst("\\." + Project.EXTENSION + "$", "");
                    model.addRow(new Object[] {f.equals(app.projects.current()) ? name + " (open)" : name,
                        TIME.format(a.lastModifiedTime().toInstant()), size(a.size())});
                } catch (IOException e) {
                    model.addRow(new Object[] {f.getFileName().toString(), "", ""});
                }
            }
        };
        reload.run();
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JButton archive = PaneKit.command("Archive", "inventory_2", () -> selected(table, files).ifPresent(f -> {
            if (refuseOpen(parent, app, f)) {
                return;
            }
            Path zip = folder.resolve("Archive").resolve(f.getFileName() + ".zip");
            try {
                Files.createDirectories(zip.getParent());
                try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
                    out.putNextEntry(new ZipEntry(f.getFileName().toString()));
                    Files.copy(f, out);
                    out.closeEntry();
                }
                Files.delete(f);
                reload.run();
                app.notify("Archived " + f.getFileName() + " to " + zip);
            } catch (IOException e) {
                JOptionPane.showMessageDialog(parent, "Could not archive: " + e.getMessage(), "Project Cleaner",
                    JOptionPane.WARNING_MESSAGE);
            }
        }));
        JButton delete = PaneKit.command("Delete", "delete", () -> selected(table, files).ifPresent(f -> {
            if (refuseOpen(parent, app, f) || JOptionPane.showConfirmDialog(parent, "Delete " + f.getFileName()
                + " for good?", "Project Cleaner", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
                return;
            }
            try {
                Files.delete(f);
                reload.run();
                app.notify("Deleted " + f.getFileName());
            } catch (IOException e) {
                JOptionPane.showMessageDialog(parent, "Could not delete: " + e.getMessage(), "Project Cleaner",
                    JOptionPane.WARNING_MESSAGE);
            }
        }));
        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.add(PaneKit.row(archive, delete), BorderLayout.NORTH);
        JScrollPane list = new JScrollPane(table);
        list.setPreferredSize(new Dimension(560, 280));
        page.add(list, BorderLayout.CENTER);
        page.add(PaneKit.hint("Archive keeps a zip copy in " + folder.resolve("Archive") + " and removes the project;"
            + " Delete removes it for good. The open project cannot be archived or deleted."), BorderLayout.SOUTH);
        JOptionPane.showMessageDialog(parent, page, "Project Cleaner", JOptionPane.PLAIN_MESSAGE);
    }

    /** Shows the open project's details and sets the banner drawn across its workspaces. */
    public static void settings(Component parent, AppContext app) {
        Path file = app.projects.current();
        JPanel info = new JPanel(new GridBagLayout());
        info.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        int r = 0;
        r = row(info, r, "Name", new JLabel(app.projects.name()));
        r = row(info, r, "File", new JLabel(file.toString()));
        try {
            BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
            r = row(info, r, "Created (UTC)", new JLabel(TIME.format(a.creationTime().toInstant())));
            r = row(info, r, "Last saved (UTC)", new JLabel(TIME.format(a.lastModifiedTime().toInstant())));
            r = row(info, r, "Size", new JLabel(size(a.size())));
        } catch (IOException e) {
            r = row(info, r, "Saved", new JLabel("Not saved yet"));
        }
        long kept = app.store.all().stream().filter(Project::keeps).count();
        row(info, r, "Items saved", new JLabel(Long.toString(kept)));

        JPanel display = new JPanel(new GridBagLayout());
        display.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JTextField text = new JTextField(app.projects.banner(), 28);
        JComboBox<Marking> color = new JComboBox<>(MARKINGS.toArray(new Marking[0]));
        Integer argb = app.projects.bannerArgb();
        Color[] custom = {argb == null ? null : new Color(argb, true)};
        MARKINGS.stream().filter(m -> m.color() != null && custom[0] != null && m.color().getRGB() == custom[0].getRGB())
            .findFirst().ifPresentOrElse(color::setSelectedItem, () -> {
                if (custom[0] != null) {
                    color.setSelectedItem(MARKINGS.get(MARKINGS.size() - 1));
                }
            });
        color.addActionListener(e -> {
            Marking m = (Marking) color.getSelectedItem();
            if (m != null && m.color() == null) {
                Color c = JColorChooser.showDialog(parent, "Banner Color", custom[0] == null ? Color.GRAY : custom[0]);
                if (c != null) {
                    custom[0] = c;
                }
            }
        });
        int d = row(display, 0, "Banner text", text);
        d = row(display, d, "Banner color", color);
        row(display, d, "", PaneKit.hint("Shown across the top and bottom of every workspace, such as a"
            + " classification marking or the name of the area of operations. Leave the text empty for none."));

        sa.app.model.ProjectDetails det = app.projects.details();
        JPanel details = new JPanel(new GridBagLayout());
        details.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JTextField title = new JTextField(det.title(), 28);
        JTextField projectId = new JTextField(det.id(), 28);
        JTextField description = new JTextField(det.description(), 28);
        JTextField start = new JTextField(det.start(), 28);
        JTextField stop = new JTextField(det.stop(), 28);
        JTextField location = new JTextField(det.location(), 28);
        location.putClientProperty("JTextField.placeholderText", "MGRS or latitude and longitude");
        int dr = row(details, 0, "Title", title);
        dr = row(details, dr, "Project ID", projectId);
        dr = row(details, dr, "Description", description);
        dr = row(details, dr, "Start date", start);
        dr = row(details, dr, "Stop date", stop);
        row(details, dr, "Location", location);
        javax.swing.JTextArea notes = new javax.swing.JTextArea(det.notes(), 10, 40);
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        java.util.Map<String, Long> byType = new java.util.TreeMap<>();
        app.store.all().stream().filter(Project::keeps).forEach(i -> byType.merge(i.cotType().startsWith("b-m-r") ? "Routes"
            : i.shape().isPresent() ? "Shapes" : i.cotType().startsWith("a-") ? "Points" : "Other", 1L,
            Long::sum));
        JPanel objects = new JPanel(new GridBagLayout());
        objects.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        int orow = 0;
        for (var en : byType.entrySet()) {
            orow = row(objects, orow, en.getKey(), new JLabel(Long.toString(en.getValue())));
        }
        if (byType.isEmpty()) {
            row(objects, 0, "", new JLabel("Nothing of yours on the map yet."));
        }

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Info", info);
        tabs.addTab("Details", details);
        tabs.addTab("Map Objects", objects);
        tabs.addTab("Notes", new javax.swing.JScrollPane(notes));
        tabs.addTab("Display", display);
        while (true) {
            if (JOptionPane.showConfirmDialog(parent, tabs, "Project Settings", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            if (!location.getText().isBlank()) {
                try {
                    sa.core.coord.CoordParser.parse(location.getText());
                } catch (IllegalArgumentException ex) {
                    JOptionPane.showMessageDialog(parent, "Cannot read that location.", "Project Settings",
                        JOptionPane.WARNING_MESSAGE);
                    continue;
                }
            }
            break;
        }
        app.projects.setDetails(new sa.app.model.ProjectDetails(title.getText().isBlank() ? det.title()
            : title.getText(), projectId.getText(), description.getText(), start.getText(), stop.getText(),
            location.getText(), notes.getText()));
        Marking m = (Marking) color.getSelectedItem();
        Color chosen = m == null ? null : m.color() != null ? m.color() : custom[0];
        app.projects.setBanner(text.getText(), chosen == null ? null : chosen.getRGB());
        app.projects.saveNow();
    }

    /** Shows a tab for each running plugin that has its own settings page. */
    public static void pluginPreferences(Component parent, AppContext app) {
        Map<String, JComponent> pages = app.plugins.preferences();
        if (pages.isEmpty()) {
            JOptionPane.showMessageDialog(parent, "No installed plugin has preferences.", "Plugin Preferences",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JTabbedPane tabs = new JTabbedPane();
        pages.forEach(tabs::addTab);
        tabs.setPreferredSize(new Dimension(520, 360));
        JOptionPane.showMessageDialog(parent, tabs, "Plugin Preferences", JOptionPane.PLAIN_MESSAGE);
    }

    private static boolean refuseOpen(Component parent, AppContext app, Path f) {
        if (f.equals(app.projects.current())) {
            JOptionPane.showMessageDialog(parent, "That project is open. Open or start another project first.",
                "Project Cleaner", JOptionPane.INFORMATION_MESSAGE);
            return true;
        }
        return false;
    }

    private static java.util.Optional<Path> selected(JTable table, List<Path> files) {
        int r = table.getSelectedRow();
        return r < 0 || r >= files.size() ? java.util.Optional.empty() : java.util.Optional.of(files.get(r));
    }

    private static String size(long bytes) {
        return bytes < 1024 ? bytes + " B" : bytes < 1024 * 1024 ? (bytes / 1024) + " KB"
            : String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    private static int row(JPanel panel, int r, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.insets = new Insets(3, 0, 3, 10);
        c.anchor = GridBagConstraints.WEST;
        panel.add(new JLabel(label), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        panel.add(field, c);
        return r + 1;
    }
}
