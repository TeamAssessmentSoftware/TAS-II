package sa.app.dialogs;

import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;
import sa.engine.ImagerySource;
import sa.engine.TilesetSource;

/** Dialog for adding an imagery server or 3D tileset. */
public final class AddLayerDialog {

    private static final String[] KINDS = {"XYZ tiles", "WMS", "WMTS", "TMS", "3D Tiles / terrain"};
    private static final String SERVERS = "imagery.servers";

    private AddLayerDialog() {
    }

    public static void show(Component parent, AppContext app) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Add a map layer");
        d.setModalityType(java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        JComboBox<String> kind = new JComboBox<>(KINDS);
        JTextField name = new JTextField(24);
        JTextArea headers = new JTextArea(3, 32);
        headers.setToolTipText("One per line, as Name: value");
        JComboBox<String> urlBox = new JComboBox<>(app.settings.get(SERVERS, "").isBlank() ? new String[0]
            : app.settings.get(SERVERS, "").split("\n"));
        urlBox.setEditable(true);
        urlBox.setSelectedItem("");
        JTextField url = (JTextField) urlBox.getEditor().getEditorComponent();
        JComboBox<String> layerBox = new JComboBox<>();
        layerBox.setEditable(true);
        JTextField layer = (JTextField) layerBox.getEditor().getEditorComponent();
        JComboBox<String> matrixBox = new JComboBox<>();
        matrixBox.setEditable(true);
        JTextField matrixSet = (JTextField) matrixBox.getEditor().getEditorComponent();
        JLabel capsNote = new JLabel(" ");
        JButton getLayers = PaneKit.command("Get Layers", "refresh", () -> {
            String u = url.getText().trim();
            boolean wmts = kind.getSelectedIndex() == 2;
            if (u.isEmpty() || (kind.getSelectedIndex() != 1 && !wmts)) {
                capsNote.setText("Get Layers works for WMS and WMTS servers");
                return;
            }
            capsNote.setText("Asking the server...");
            Map<String, String> h = parseHeaders(headers.getText());
            sa.app.comms.HttpLogins.header(app.settings, u).ifPresent(v -> h.putIfAbsent("Authorization", v));
            Thread.ofVirtual().name("capabilities").start(() -> {
                try {
                    sa.app.maps.Capabilities.Offer offer = sa.app.maps.Capabilities.fetch(u, wmts, h);
                    SwingUtilities.invokeLater(() -> {
                        layerBox.removeAllItems();
                        offer.layers().forEach(layerBox::addItem);
                        matrixBox.removeAllItems();
                        offer.matrixSets().forEach(matrixBox::addItem);
                        capsNote.setText(offer.layers().size() + " layers");
                    });
                } catch (java.io.IOException | IllegalArgumentException ex) {
                    SwingUtilities.invokeLater(() -> capsNote.setText("Cannot read the layers: " + ex.getMessage()));
                }
            });
        });
        JTextField format = new JTextField("image/png", 12);
        JCheckBox geographic = new JCheckBox("EPSG:4326 tiling");
        JSpinner maxLevel = new JSpinner(new SpinnerNumberModel(19, 1, 24, 1));
        JSpinner refresh = new JSpinner(new SpinnerNumberModel(0, 0, 86_400, 60));
        JLabel error = new JLabel(" ");
        error.setForeground(Theme.palette().alert());

        JPanel f = new JPanel(new GridBagLayout());
        f.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        int r = 0;
        r = row(f, r, "Type", kind);
        r = row(f, r, "Name", name);
        r = row(f, r, "URL", urlBox);
        r = row(f, r, "", PaneKit.hint("XYZ uses {z}/{x}/{y} (or {-y} for TMS rows). {date} and {datetime} are "
            + "filled with the current time for live feeds."));
        r = row(f, r, "", PaneKit.row(getLayers, capsNote));
        r = row(f, r, "Layer", layerBox);
        r = row(f, r, "Tile matrix set", matrixBox);
        r = row(f, r, "Format", format);
        r = row(f, r, "", geographic);
        r = row(f, r, "Max level", maxLevel);
        r = row(f, r, "Refresh (seconds)", refresh);
        r = row(f, r, "Headers", new javax.swing.JScrollPane(headers));

        Runnable add = () -> {
            try {
                String n = name.getText().isBlank() ? url.getText().trim() : name.getText().trim();
                String u = url.getText().trim();
                if (u.isEmpty()) {
                    throw new IllegalArgumentException("a URL is needed");
                }
                Map<String, String> h = parseHeaders(headers.getText());
                if (h.keySet().stream().noneMatch(k -> k.equalsIgnoreCase("Authorization"))) {
                    sa.app.comms.HttpLogins.header(app.settings, u).ifPresent(v -> h.put("Authorization", v));
                }
                int max = (Integer) maxLevel.getValue();
                int ref = (Integer) refresh.getValue();
                switch (kind.getSelectedIndex()) {
                    case 0 -> app.layers.addCustom(new ImagerySource.UrlTemplate(n, u, h, 0, max, 256,
                        geographic.isSelected(), null, ref));
                    case 1 -> app.layers.addCustom(new ImagerySource.Wms(n, u, layer.getText().trim(),
                        format.getText().trim(), h, max, null, ref));
                    case 2 -> app.layers.addCustom(new ImagerySource.Wmts(n, u, layer.getText().trim(), "default",
                        matrixSet.getText().trim(), format.getText().trim(), geographic.isSelected(), h, max, null, ref));
                    case 3 -> app.layers.addCustom(new ImagerySource.Tms(n, u, null, h, max, null, ref));
                    default -> app.layers.addCustomTileset(new TilesetSource.Url(n, u, h));
                }
                java.util.LinkedHashSet<String> saved = new java.util.LinkedHashSet<>();
                saved.add(u);
                saved.addAll(java.util.Arrays.asList(app.settings.get(SERVERS, "").split("\n")));
                saved.remove("");
                app.settings.set(SERVERS, String.join("\n", saved.stream().limit(20).toList()));
                d.dispose();
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
            }
        };
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r++;
        c.gridx = 1;
        c.anchor = GridBagConstraints.EAST;
        f.add(PaneKit.row(PaneKit.command("Cancel", null, d::dispose), PaneKit.command("Add", "add", add)), c);
        c.gridy = r;
        c.anchor = GridBagConstraints.WEST;
        f.add(error, c);
        d.setContentPane(f);
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    static Map<String, String> parseHeaders(String text) {
        Map<String, String> h = new LinkedHashMap<>();
        for (String line : text.split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("header lines are Name: value");
            }
            h.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
        }
        return h;
    }

    private static int row(JPanel f, int r, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.gridx = 0;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(2, 0, 2, 10);
        f.add(new JLabel(label), c);
        c.gridx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        f.add(field, c);
        return r + 1;
    }
}
