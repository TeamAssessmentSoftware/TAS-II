package sa.app.plugins;

import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;
import sa.app.AppContext;
import sa.app.ui.PaneKit;

/** The Plugins pane, which lists, installs, turns off and removes plugins. */
public final class PluginsPane {

    private static final String[] COLUMNS = {"Plugin", "Version", "Status"};

    private PluginsPane() {
    }

    public static JComponent create(AppContext app) {
        Plugins plugins = app.plugins;
        java.util.concurrent.atomic.AtomicReference<List<Plugins.Entry>> rows =
            new java.util.concurrent.atomic.AtomicReference<>(plugins.entries());
        AbstractTableModel model = new AbstractTableModel() {
            @Override
            public int getRowCount() {
                return rows.get().size();
            }

            @Override
            public int getColumnCount() {
                return COLUMNS.length;
            }

            @Override
            public String getColumnName(int c) {
                return COLUMNS[c];
            }

            @Override
            public Object getValueAt(int r, int c) {
                Plugins.Entry e = rows.get().get(r);
                return switch (c) {
                    case 0 -> e.name();
                    case 1 -> e.version();
                    default -> e.status();
                };
            }
        };
        JTable table = new JTable(model) {
            @Override
            public String getToolTipText(java.awt.event.MouseEvent ev) {
                int r = rowAtPoint(ev.getPoint());
                if (r < 0 || r >= rows.get().size()) {
                    return null;
                }
                Plugins.Entry e = rows.get().get(r);
                return e.description().isBlank() ? e.jar().getFileName().toString()
                    : e.description() + " (" + e.jar().getFileName() + ")";
            }
        };
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        plugins.addListener(() -> SwingUtilities.invokeLater(() -> {
            rows.set(plugins.entries());
            model.fireTableDataChanged();
        }));

        JButton install = new JButton("Install");
        install.setToolTipText("Copy a plugin jar into the plugins folder and start it");
        install.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Install Plugin");
            fc.setFileFilter(new FileNameExtensionFilter("Plugin jars", "jar"));
            if (fc.showOpenDialog(table) == JFileChooser.APPROVE_OPTION) {
                try {
                    plugins.install(fc.getSelectedFile().toPath());
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(table, "Could not install: " + ex.getMessage(), "Plugins",
                        JOptionPane.WARNING_MESSAGE);
                }
            }
        });
        JButton toggle = new JButton("Turn Off");
        toggle.addActionListener(e -> selected(table, rows.get()).ifPresent(p -> plugins.setEnabled(p.jar(), !p.enabled())));
        table.getSelectionModel().addListSelectionListener(e ->
            toggle.setText(selected(table, rows.get()).map(p -> p.enabled() ? "Turn Off" : "Turn On").orElse("Turn Off")));
        JButton remove = new JButton("Remove");
        remove.addActionListener(e -> selected(table, rows.get()).ifPresent(p -> {
            if (JOptionPane.showConfirmDialog(table, "Remove " + p.name() + "?", "Plugins",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                try {
                    plugins.remove(p.jar());
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(table, ex.getMessage(), "Plugins", JOptionPane.WARNING_MESSAGE);
                }
            }
        }));
        JButton folder = new JButton("Open Folder");
        folder.addActionListener(e -> {
            try {
                Files.createDirectories(plugins.folder());
                java.awt.Desktop.getDesktop().open(plugins.folder().toFile());
            } catch (IOException | RuntimeException ex) {
                app.notify("Plugins are kept in " + plugins.folder());
            }
        });

        JPanel page = new JPanel(new BorderLayout(0, 6));
        page.setBorder(BorderFactory.createEmptyBorder(8, 6, 8, 6));
        page.add(PaneKit.row(install, toggle, remove, folder), BorderLayout.NORTH);
        page.add(new JScrollPane(table), BorderLayout.CENTER);
        page.add(PaneKit.hint("Plugins run with the same access as TAS II, so install only plugins you trust."
            + " Turning a plugin off or removing it takes effect when TAS II next starts. Plugins are kept in "
            + plugins.folder() + "."), BorderLayout.SOUTH);
        return page;
    }

    private static java.util.Optional<Plugins.Entry> selected(JTable table, List<Plugins.Entry> rows) {
        int r = table.getSelectedRow();
        return r < 0 || r >= rows.size() ? java.util.Optional.empty() : java.util.Optional.of(rows.get(r));
    }
}
