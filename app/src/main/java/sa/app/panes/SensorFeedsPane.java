package sa.app.panes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.model.SensorFeeds;
import sa.app.ui.PaneKit;

/** Sensor Feeds pane that keeps video and sensor stream addresses and opens them in the system player. */
public final class SensorFeedsPane {

    private static final String KEY = "feeds.list";

    private SensorFeedsPane() {
    }

    public static JComponent create(AppContext app) {
        DefaultTableModel model = new DefaultTableModel(new String[] {"Name", "Address"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setFillsViewportHeight(true);
        List<SensorFeeds.Feed> feeds = new ArrayList<>(SensorFeeds.parse(app.settings.get(KEY, "")));

        // Saves the list and shows it again.
        Runnable save = () -> {
            app.settings.set(KEY, SensorFeeds.format(feeds));
            model.setRowCount(0);
            feeds.forEach(f -> model.addRow(new Object[] {f.name(), f.url()}));
        };
        JButton add = PaneKit.tool("add", null, "Add a feed", () -> edit(table, null).ifPresent(f -> {
            feeds.add(f);
            save.run();
        }));
        JButton change = PaneKit.tool("edit", null, "Edit the selected feed", () -> {
            int r = table.getSelectedRow();
            if (r >= 0) {
                edit(table, feeds.get(r)).ifPresent(f -> {
                    feeds.set(r, f);
                    save.run();
                });
            }
        });
        JButton open = PaneKit.tool("play_arrow", null, "Open in the system video player", () -> {
            int r = table.getSelectedRow();
            if (r >= 0) {
                play(app, feeds.get(r));
            }
        });
        JButton remove = PaneKit.tool("remove", null, "Remove the selected feed", () -> {
            int r = table.getSelectedRow();
            if (r >= 0) {
                feeds.remove(r);
                save.run();
            }
        });
        JButton importFeeds = PaneKit.tool("upload_file", null, "Import feeds from a list", () -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileFilter(new FileNameExtensionFilter("Feed lists (.txt, .tsv)", "txt", "tsv"));
            if (fc.showOpenDialog(table) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            try {
                List<SensorFeeds.Feed> read = SensorFeeds.parse(Files.readString(fc.getSelectedFile().toPath(),
                    StandardCharsets.UTF_8));
                feeds.addAll(read);
                save.run();
                app.notify("Imported " + read.size() + " feeds");
            } catch (IOException e) {
                app.notify("Cannot read the list: " + e.getMessage());
            }
        });
        JButton export = PaneKit.tool("open_in_new", null, "Export all feeds", () -> {
            JFileChooser fc = new JFileChooser();
            fc.setSelectedFile(new java.io.File("feeds.txt"));
            if (fc.showSaveDialog(table) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            Path out = fc.getSelectedFile().toPath();
            try {
                Files.writeString(out, SensorFeeds.format(feeds) + "\n", StandardCharsets.UTF_8);
                app.notify("Exported " + feeds.size() + " feeds to " + out.getFileName());
            } catch (IOException e) {
                app.notify("Cannot write the list: " + e.getMessage());
            }
        });
        save.run();
        return PaneKit.pane(PaneKit.toolbar(add, change, open, remove, importFeeds, export), new JScrollPane(table));
    }

    // Asks for a feed's name and address until they are usable or the user cancels.
    private static java.util.Optional<SensorFeeds.Feed> edit(JComponent parent, SensorFeeds.Feed start) {
        JTextField name = new JTextField(start == null ? "" : start.name(), 20);
        JTextField url = new JTextField(start == null ? "rtsp://" : start.url(), 28);
        PaneKit.focusWhenShown(name);
        JPanel form = PaneKit.column();
        form.add(PaneKit.stretch(new JLabel("Name"), new JComponent[] {name}));
        form.add(PaneKit.stretch(new JLabel("Address"), new JComponent[] {url}));
        while (JOptionPane.showConfirmDialog(parent, form, start == null ? "Add Feed" : "Edit Feed",
            JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            SensorFeeds.Feed f = new SensorFeeds.Feed(name.getText(), url.getText());
            String problem = SensorFeeds.problem(f);
            if (problem == null) {
                return java.util.Optional.of(f);
            }
            JOptionPane.showMessageDialog(parent, problem, "Feed", JOptionPane.WARNING_MESSAGE);
        }
        return java.util.Optional.empty();
    }

    // Hands the stream to the desktop's player for its address scheme.
    private static void play(AppContext app, SensorFeeds.Feed f) {
        Thread t = new Thread(() -> {
            try {
                java.awt.Desktop.getDesktop().browse(new java.net.URI(f.url()));
            } catch (IOException | java.net.URISyntaxException | UnsupportedOperationException e) {
                app.notify("No player on this computer opens " + f.url() + ". Install one such as VLC.");
            }
        }, "open-feed");
        t.setDaemon(true);
        t.start();
    }
}
