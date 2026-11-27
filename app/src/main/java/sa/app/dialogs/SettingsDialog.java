package sa.app.dialogs;

import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import javax.swing.BorderFactory;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.Settings;
import sa.app.model.Self;
import sa.app.ui.Palette;
import sa.app.ui.PaneKit;

/** Who you are on the network, the look, and your own keys for keyed map services. */
public final class SettingsDialog {

    private SettingsDialog() {
    }

    public static void show(Component parent, AppContext app) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), "Settings");
        d.setModalityType(java.awt.Dialog.ModalityType.APPLICATION_MODAL);
        Settings s = app.settings;
        JTextField callsign = new JTextField(s.get(Settings.CALLSIGN, ""), 18);
        JComboBox<String> team = new JComboBox<>(Self.TEAMS.toArray(String[]::new));
        team.setSelectedItem(s.get(Settings.TEAM, "Cyan"));
        JComboBox<String> role = new JComboBox<>(Self.ROLES.toArray(String[]::new));
        role.setSelectedItem(s.get(Settings.ROLE, "Team Member"));
        JComboBox<String> theme = new JComboBox<>(new String[] {Palette.TAKX.name(), Palette.TAS_BLUE.name()});
        theme.setSelectedItem(s.get(Settings.THEME, Palette.TAKX.name()));
        JPasswordField google = new JPasswordField(s.get(Settings.GOOGLE_KEY, ""), 24);
        JPasswordField bing = new JPasswordField(s.get(Settings.BING_KEY, ""), 24);
        JPasswordField ion = new JPasswordField(s.get(Settings.ION_TOKEN, ""), 24);

        JPanel f = new JPanel(new GridBagLayout());
        f.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        int r = 0;
        r = heading(f, r, "Identity");
        r = row(f, r, "Callsign", callsign);
        r = row(f, r, "Team", team);
        r = row(f, r, "Role", role);
        r = heading(f, r, "Appearance");
        r = row(f, r, "Theme", theme);
        r = row(f, r, "", PaneKit.hint("A new theme applies at the next start."));
        r = heading(f, r, "Map service keys");
        r = row(f, r, "Google Maps Platform", google);
        r = row(f, r, "Bing Maps", bing);
        r = row(f, r, "Cesium ion token", ion);
        r = row(f, r, "", PaneKit.hint("Keys are stored in your settings file, readable by your account only."));

        Runnable save = () -> {
            String cs = callsign.getText().trim();
            if (cs.isEmpty()) {
                callsign.requestFocusInWindow();
                return;
            }
            s.set(Settings.CALLSIGN, cs);
            s.set(Settings.TEAM, (String) team.getSelectedItem());
            s.set(Settings.ROLE, (String) role.getSelectedItem());
            s.set(Settings.THEME, (String) theme.getSelectedItem());
            s.set(Settings.GOOGLE_KEY, new String(google.getPassword()).trim());
            s.set(Settings.BING_KEY, new String(bing.getPassword()).trim());
            s.set(Settings.ION_TOKEN, new String(ion.getPassword()).trim());
            app.self.setIdentity(cs, (String) team.getSelectedItem(), (String) role.getSelectedItem());
            d.dispose();
        };
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.gridx = 1;
        c.anchor = GridBagConstraints.EAST;
        c.insets = new Insets(12, 0, 0, 0);
        f.add(PaneKit.row(PaneKit.command("Cancel", null, d::dispose), PaneKit.command("Save", "settings", save)), c);
        d.setContentPane(f);
        d.pack();
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    private static int heading(JPanel f, int r, String text) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = r;
        c.gridx = 0;
        c.gridwidth = 2;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(r == 0 ? 0 : 10, 0, 4, 0);
        JLabel l = new JLabel(text);
        l.setFont(l.getFont().deriveFont(java.awt.Font.BOLD, 13f));
        f.add(l, c);
        return r + 1;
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
