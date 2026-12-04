package sa.app.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import sa.app.ProjectFiles;
import sa.app.model.Project;
import sa.app.model.ProjectDetails;
import sa.app.ui.PaneKit;

/** Project Explorer listing saved projects with their details and a picture of the map. */
public final class ProjectExplorer {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private ProjectExplorer() {
    }

    /** Shows the projects folder and returns the project picked, or null when canceled. */
    public static Path pick(Component parent, ProjectFiles projects) {
        List<Path> files = new ArrayList<>();
        DefaultTableModel model = new DefaultTableModel(new String[] {"Title", "Project ID", "Last saved (UTC)"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        if (Files.isDirectory(ProjectFiles.folder())) {
            try (Stream<Path> s = Files.list(ProjectFiles.folder())) {
                for (Path f : s.filter(p -> p.getFileName().toString().endsWith("." + Project.EXTENSION)).sorted().toList()) {
                    ProjectDetails d = ProjectDetails.load(f);
                    files.add(f);
                    model.addRow(new Object[] {d.title(), d.id(), TIME.format(Files.getLastModifiedTime(f).toInstant())});
                }
            } catch (IOException e) {
                model.addRow(new Object[] {"Cannot list projects: " + e.getMessage(), "", ""});
            }
        }
        JTable table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        JLabel picture = new JLabel("No picture", JLabel.CENTER);
        picture.setPreferredSize(new Dimension(320, 180));
        JTextArea info = new JTextArea(6, 28);
        info.setEditable(false);
        info.setLineWrap(true);
        info.setWrapStyleWord(true);
        Path[] chosen = {null};
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Project Explorer");
        d.setModalityType(java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        table.getSelectionModel().addListSelectionListener(e -> {
            int r = table.getSelectedRow();
            if (r < 0 || r >= files.size()) {
                return;
            }
            Path f = files.get(r);
            ProjectDetails det = ProjectDetails.load(f);
            info.setText("Title: " + det.title() + "\nProject ID: " + det.id() + "\nDescription: " + det.description()
                + "\nDates: " + det.start() + (det.stop().isEmpty() ? "" : " to " + det.stop())
                + "\nFile: " + f + (f.equals(projects.current()) ? "\nOpen now" : ""));
            Path snap = ProjectFiles.snapshotFor(f);
            if (Files.isRegularFile(snap)) {
                picture.setIcon(new ImageIcon(snap.toString()));
                picture.setText(null);
            } else {
                picture.setIcon(null);
                picture.setText("No picture");
            }
        });
        JButton open = new JButton("Open");
        open.addActionListener(e -> {
            int r = table.getSelectedRow();
            if (r >= 0 && r < files.size()) {
                chosen[0] = files.get(r);
                d.dispose();
            }
        });
        table.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
            javax.swing.KeyStroke.getKeyStroke("ENTER"), "open");
        table.getActionMap().put("open", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                open.doClick();
            }
        });
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    open.doClick();
                }
            }
        });
        JButton browse = new JButton("Browse...");
        browse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(ProjectFiles.folder().toFile());
            fc.setFileFilter(new FileNameExtensionFilter("TAS II projects (." + Project.EXTENSION + ")", Project.EXTENSION));
            if (fc.showOpenDialog(d) == JFileChooser.APPROVE_OPTION) {
                chosen[0] = fc.getSelectedFile().toPath();
                d.dispose();
            }
        });
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> d.dispose());
        JPanel side = new JPanel(new BorderLayout(0, 6));
        side.add(picture, BorderLayout.NORTH);
        side.add(new JScrollPane(info), BorderLayout.CENTER);
        JPanel body = new JPanel(new BorderLayout(8, 8));
        body.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JScrollPane list = new JScrollPane(table);
        list.setPreferredSize(new Dimension(420, 300));
        body.add(list, BorderLayout.CENTER);
        body.add(side, BorderLayout.EAST);
        body.add(PaneKit.trailing(browse, open, cancel), BorderLayout.SOUTH);
        d.setContentPane(body);
        d.getRootPane().setDefaultButton(open);
        d.pack();
        d.setLocationRelativeTo(parent);
        for (int i = 0; i < files.size(); i++) {
            if (files.get(i).equals(projects.current())) {
                table.setRowSelectionInterval(i, i);
            }
        }
        d.setVisible(true);
        return chosen[0];
    }
}
