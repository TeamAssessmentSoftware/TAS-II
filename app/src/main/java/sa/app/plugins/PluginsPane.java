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
                    sa.app.AppContext.SYSTEM.error("Plugins", "Could not install: " + ex.getMessage());
                }
            }
        });
        JButton get = new JButton("Get Plugins");
        get.setToolTipText("Download a plugin from Team Assessment Software");
        get.addActionListener(e -> getPlugins(table, plugins));
        JButton toggle = new JButton("Turn Off");
        toggle.addActionListener(e -> selected(table, rows.get()).ifPresent(p -> plugins.setEnabled(p.jar(), !p.enabled())));
        table.getSelectionModel().addListSelectionListener(e ->
            toggle.setText(selected(table, rows.get()).map(p -> p.enabled() ? "Turn Off" : "Turn On").orElse("Turn Off")));
        JButton remove = new JButton("Remove");
        remove.addActionListener(e -> selected(table, rows.get()).ifPresent(p -> {
            if (JOptionPane.showConfirmDialog(table, "Remove " + p.name() + "?", "Plugins",
                JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                plugins.remove(p.jar());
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
        page.add(PaneKit.row(get, install, toggle, remove, folder), BorderLayout.NORTH);
        page.add(new JScrollPane(table), BorderLayout.CENTER);
        page.add(PaneKit.hint("Plugins run with the same access as TAS II, so install only plugins you trust."
            + " Turning a plugin off or removing it takes effect when TAS II next starts. Plugins are kept in "
            + plugins.folder() + "."), BorderLayout.SOUTH);
        return page;
    }

    // Lists the server's plugins and installs the one picked.
    private static void getPlugins(JComponent owner, Plugins plugins) {
        background(owner, () -> PluginStore.list(PluginStore.BASE), items -> {
            if (items.isEmpty()) {
                sa.app.AppContext.SYSTEM.info("Get Plugins", "No plugins are published yet.");
                return;
            }
            Object pick = JOptionPane.showInputDialog(owner, "Plugin to install:", "Get Plugins",
                JOptionPane.PLAIN_MESSAGE, null, items.toArray(), items.get(0));
            if (pick instanceof PluginStore.Item item) {
                background(owner, () -> PluginStore.download(PluginStore.BASE, item), plugins::install);
            }
        });
    }

    private interface Step<T> {
        void accept(T value) throws IOException;
    }

    // Runs work off the event thread and its result on it, showing any failure.
    private static <T> void background(JComponent owner, java.util.concurrent.Callable<T> work, Step<T> then) {
        new javax.swing.SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return work.call();
            }

            @Override
            protected void done() {
                try {
                    then.accept(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException | IOException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    sa.app.AppContext.SYSTEM.error("Get Plugins", "Could not get the plugin: " + cause.getMessage());
                }
            }
        }.execute();
    }

    private static java.util.Optional<Plugins.Entry> selected(JTable table, List<Plugins.Entry> rows) {
        int r = table.getSelectedRow();
        return r < 0 || r >= rows.size() ? java.util.Optional.empty() : java.util.Optional.of(rows.get(r));
    }
}
