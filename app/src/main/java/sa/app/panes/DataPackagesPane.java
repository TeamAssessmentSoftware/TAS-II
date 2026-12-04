package sa.app.panes;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.Product;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;
import sa.core.cot.CotEvent;
import sa.core.cot.DataPackages;
import sa.core.cot.RangeFans;

/** Data Packages pane that makes, imports and lists TAK data packages in the packages folder. */
public final class DataPackagesPane {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private DataPackagesPane() {
    }

    /** The folder data packages are kept in. */
    public static Path folder() {
        return Product.dataDir().resolve("datapackages");
    }

    public static JComponent create(AppContext app) {
        DefaultTableModel model = new DefaultTableModel(new String[] {"Name", "Modified", "Size"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        List<Path> rows = new ArrayList<>();
        List<String> log = new ArrayList<>();

        // Lists the packages folder again.
        Runnable refresh = () -> {
            rows.clear();
            model.setRowCount(0);
            if (!Files.isDirectory(folder())) {
                return;
            }
            try (Stream<Path> s = Files.list(folder())) {
                for (Path p : s.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .sorted().toList()) {
                    rows.add(p);
                    model.addRow(new Object[] {p.getFileName().toString(),
                        TIME.format(Files.getLastModifiedTime(p).toInstant()), Files.size(p) / 1024 + " KB"});
                }
            } catch (IOException e) {
                app.notify("Cannot list data packages: " + e.getMessage());
            }
        };

        JButton create = PaneKit.tool("add", null, "New data package", () -> {
            if (createPackage(app, table, log)) {
                refresh.run();
            }
        });
        JButton importFile = PaneKit.tool("upload_file", null, "Import a data package", () -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileFilter(new FileNameExtensionFilter("TAK data packages (.zip)", "zip"));
            if (fc.showOpenDialog(table) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            try {
                Files.createDirectories(folder());
                Path copy = folder().resolve(fc.getSelectedFile().getName());
                if (!copy.equals(fc.getSelectedFile().toPath())) {
                    Files.copy(fc.getSelectedFile().toPath(), copy, StandardCopyOption.REPLACE_EXISTING);
                }
                if (app.settings.getBool(sa.app.Settings.PACKAGES_LOAD_ON_IMPORT, true)) {
                    load(app, copy, log);
                } else {
                    log.add(TIME.format(Instant.now()) + "  Imported " + copy.getFileName());
                }
            } catch (IOException e) {
                app.notify("Cannot import: " + e.getMessage());
            }
            refresh.run();
        });
        JButton load = PaneKit.tool("map", null, "Put the selected package's items on the map", () -> {
            int r = table.getSelectedRow();
            if (r >= 0 && r < rows.size()) {
                load(app, rows.get(r), log);
            }
        });
        JButton delete = PaneKit.tool("delete", null, "Delete the selected package", () -> {
            int r = table.getSelectedRow();
            if (r >= 0 && r < rows.size() && JOptionPane.showConfirmDialog(table, "Delete "
                + rows.get(r).getFileName() + "?", "Delete", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                try {
                    Files.deleteIfExists(rows.get(r));
                    log.add(TIME.format(Instant.now()) + "  Deleted " + rows.get(r).getFileName());
                } catch (IOException e) {
                    app.notify("Cannot delete: " + e.getMessage());
                }
                refresh.run();
            }
        });
        JButton transfers = PaneKit.tool("table_rows", null, "Transfer log", () -> {
            JTextArea text = new JTextArea(log.isEmpty() ? "No transfers yet." : String.join("\n", log), 12, 50);
            text.setEditable(false);
            JOptionPane.showMessageDialog(table, new JScrollPane(text), "Transfer Log", JOptionPane.PLAIN_MESSAGE);
        });
        JButton open = PaneKit.tool("folder_open", null, "Open the packages folder", () -> {
            try {
                Files.createDirectories(folder());
                if (java.awt.Desktop.isDesktopSupported()) {
                    java.awt.Desktop.getDesktop().open(folder().toFile());
                } else {
                    app.notify("The packages folder is " + folder());
                }
            } catch (IOException | UnsupportedOperationException e) {
                app.notify("The packages folder is " + folder());
            }
        });
        JButton reload = PaneKit.tool("refresh", null, "Refresh", refresh);
        refresh.run();
        return PaneKit.pane(PaneKit.toolbar(create, importFile, load, delete, transfers, open, reload),
            new JScrollPane(table));
    }

    // Asks what to package and writes it into the packages folder.
    private static boolean createPackage(AppContext app, JComponent parent, List<String> log) {
        JTextField name = new JTextField(app.projects.name(), 18);
        JComboBox<String> what = new JComboBox<>(new String[] {"Everything of mine on the map", "MultiSelector selection",
            "Selected item"});
        JPanel form = PaneKit.column();
        form.add(PaneKit.stretch(new JLabel("Name"), new JComponent[] {name}));
        form.add(PaneKit.stretch(new JLabel("Contents"), new JComponent[] {what}));
        if (JOptionPane.showConfirmDialog(parent, form, "New Data Package", JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return false;
        }
        List<MapItem> items = switch (what.getSelectedIndex()) {
            case 1 -> app.multi.uids().stream().map(u -> app.store.get(u).orElse(null))
                .filter(java.util.Objects::nonNull).toList();
            case 2 -> app.store.selected().map(List::of).orElse(List.of());
            default -> app.store.all().stream().filter(i -> i.origin() == MapItem.Origin.MINE).toList();
        };
        List<CotEvent> events = items.stream().map(MapItem::lastEvent).filter(java.util.Objects::nonNull)
            .filter(e -> !RangeFans.isFan(e)).toList();
        if (events.isEmpty()) {
            app.notify("Nothing to package");
            return false;
        }
        String safe = name.getText().strip().replaceAll("[\\\\/:*?\"<>|]", "_");
        Path file = folder().resolve((safe.isEmpty() ? "DataPackage" : safe) + ".zip");
        try {
            Files.createDirectories(folder());
            try (OutputStream out = Files.newOutputStream(file)) {
                DataPackages.write(out, UUID.randomUUID().toString(), name.getText().strip(), events);
            }
            log.add(TIME.format(Instant.now()) + "  Created " + file.getFileName() + " with " + events.size()
                + " items");
            app.notify("Saved " + file.getFileName() + " with " + events.size() + " items");
            return true;
        } catch (IOException e) {
            app.notify("Cannot save the package: " + e.getMessage());
            return false;
        }
    }

    // Puts a package's map items on the map.
    private static void load(AppContext app, Path file, List<String> log) {
        try (InputStream in = Files.newInputStream(file)) {
            List<CotEvent> events = DataPackages.read(in);
            events.forEach(e -> app.store.put(MapItem.from(e, MapItem.Origin.FILE)));
            log.add(TIME.format(Instant.now()) + "  Imported " + file.getFileName() + " with " + events.size()
                + " items");
            app.notify("Added " + events.size() + " items from " + file.getFileName());
        } catch (IOException e) {
            app.notify("Cannot read " + file.getFileName() + ": " + e.getMessage());
        }
    }
}
