package sa.app.panes;

import java.awt.Desktop;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.model.Attachments;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.CotBuilders;
import sa.core.cot.CotEvent;
import sa.core.cot.DataPackages;

/** Files and Media panes listing the files kept with the project. */
public final class FilesPane {

    private FilesPane() {
    }

    /** Files pane with every attachment. */
    public static JComponent files(AppContext app) {
        return create(app, false);
    }

    /** Media pane with photos, video and audio only. */
    public static JComponent media(AppContext app) {
        return create(app, true);
    }

    private static JComponent create(AppContext app, boolean mediaOnly) {
        DefaultTableModel model = new DefaultTableModel(new String[] {"Type", "Name", "Size"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        List<Attachments.Attachment> rows = new ArrayList<>();

        // Lists the project's files again.
        Runnable refresh = () -> {
            rows.clear();
            model.setRowCount(0);
            try {
                for (Attachments.Attachment a : Attachments.list(folder(app))) {
                    if (!mediaOnly || a.type() != Attachments.Type.FILE) {
                        rows.add(a);
                        model.addRow(new Object[] {label(a.type()), a.name(), size(a.size())});
                    }
                }
            } catch (IOException e) {
                app.notify("Cannot list the project files: " + e.getMessage());
            }
        };
        app.projects.onName(n -> SwingUtilities.invokeLater(refresh));

        JButton add = PaneKit.tool("add", null, mediaOnly ? "Add media" : "Attach a file", () -> {
            JFileChooser fc = new JFileChooser();
            fc.setMultiSelectionEnabled(true);
            if (fc.showOpenDialog(table) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            for (java.io.File f : fc.getSelectedFiles()) {
                try {
                    Attachments.add(folder(app), f.toPath());
                } catch (IOException e) {
                    app.notify("Cannot add " + f.getName() + ": " + e.getMessage());
                }
            }
            refresh.run();
        });
        JButton open = PaneKit.tool("open_in_new", null, mediaOnly ? "Open in the player" : "Open", () ->
            selected(table, rows).ifPresent(a -> openFile(app, a.path())));
        JButton rename = PaneKit.tool("edit", null, "Rename", () -> selected(table, rows).ifPresent(a -> {
            String name = (String) JOptionPane.showInputDialog(table, "Name", "Rename", JOptionPane.PLAIN_MESSAGE,
                null, null, a.name());
            if (name != null && !name.equals(a.name())) {
                try {
                    Attachments.rename(a.path(), name);
                } catch (IOException e) {
                    app.notify("Cannot rename: " + e.getMessage());
                }
                refresh.run();
            }
        }));
        JButton drop = PaneKit.tool("add_location", null, "Drop on the map at the middle of the globe", () ->
            selected(table, rows).ifPresent(a -> {
                if (app.activeGlobe() == null || app.activeGlobe().controller() == null) {
                    return;
                }
                var c = app.activeGlobe().controller().state();
                CotEvent e = CotBuilders.spot(UUID.randomUUID().toString(), a.name(), c.latitude(), c.longitude(),
                    0xFFFFFFFF, false, "Attachment: " + a.name(), app.comms.identity(), Instant.now());
                app.store.put(MapItem.from(e, MapItem.Origin.MINE));
            }));
        JButton pack = PaneKit.tool("inventory_2", null, "Save as a data package", () ->
            selected(table, rows).ifPresent(a -> savePackage(app, table, a)));
        JButton remove = PaneKit.tool("remove", null, "Remove", () -> selected(table, rows).ifPresent(a -> {
            if (JOptionPane.showConfirmDialog(table, "Delete " + a.name() + " from the project?", "Remove",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                try {
                    Files.deleteIfExists(a.path());
                } catch (IOException e) {
                    app.notify("Cannot remove: " + e.getMessage());
                }
                refresh.run();
            }
        }));
        JButton folder = PaneKit.tool("folder_open", null, "Open the project files folder", () -> {
            try {
                Files.createDirectories(folder(app));
                openFile(app, folder(app));
            } catch (IOException e) {
                app.notify("Cannot open the folder: " + e.getMessage());
            }
        });
        refresh.run();
        return PaneKit.pane(PaneKit.toolbar(add, open, rename, drop, pack, remove, folder), new JScrollPane(table));
    }

    private static Path folder(AppContext app) {
        return Attachments.folderFor(app.projects.current());
    }

    private static java.util.Optional<Attachments.Attachment> selected(JTable table, List<Attachments.Attachment> rows) {
        int r = table.getSelectedRow();
        return r >= 0 && r < rows.size() ? java.util.Optional.of(rows.get(r)) : java.util.Optional.empty();
    }

    // Opens a file or folder with the desktop's own program.
    private static void openFile(AppContext app, Path p) {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            app.notify("This desktop cannot open files from " + sa.app.Product.NAME + ". The file is " + p);
            return;
        }
        Thread t = new Thread(() -> {
            try {
                Desktop.getDesktop().open(p.toFile());
            } catch (IOException e) {
                app.notify("Cannot open " + p.getFileName() + ": " + e.getMessage());
            }
        }, "open-file");
        t.setDaemon(true);
        t.start();
    }

    // Saves one file as a TAK data package other TAK clients can import.
    private static void savePackage(AppContext app, JComponent parent, Attachments.Attachment a) {
        JFileChooser fc = new JFileChooser();
        String stem = a.name().contains(".") ? a.name().substring(0, a.name().lastIndexOf('.')) : a.name();
        fc.setSelectedFile(new java.io.File(stem + ".zip"));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path out = fc.getSelectedFile().toPath();
        try (OutputStream os = Files.newOutputStream(out)) {
            DataPackages.write(os, UUID.randomUUID().toString(), stem, List.of(), List.of(a.path()));
            app.notify("Saved " + out.getFileName());
        } catch (IOException e) {
            app.notify("Cannot save the package: " + e.getMessage());
        }
    }

    private static String label(Attachments.Type t) {
        return switch (t) {
            case PHOTO -> "Photo";
            case VIDEO -> "Video";
            case AUDIO -> "Audio";
            case FILE -> "File";
        };
    }

    private static String size(long bytes) {
        return bytes < 1024 ? bytes + " B" : bytes < 1024 * 1024
            ? String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
            : String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024);
    }
}
