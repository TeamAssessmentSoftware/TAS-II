package sa.app.dialogs;

import java.awt.BorderLayout;
import java.awt.Component;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import sa.app.AppContext;
import sa.app.comms.HttpLogins;
import sa.app.ui.PaneKit;

/** Cached HTTP Authorizations dialog for adding and removing web server logins. */
public final class ServerPasswordsDialog {

    private ServerPasswordsDialog() {
    }

    public static void show(Component parent, AppContext app) {
        DefaultTableModel model = new DefaultTableModel(new String[] {"Server", "User"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable table = new JTable(model);
        Runnable reload = () -> {
            model.setRowCount(0);
            HttpLogins.list(app.settings).forEach(l -> model.addRow(new Object[] {l.host(), l.user()}));
        };
        JButton add = PaneKit.command("Add Login", "add", () -> {
            JTextField host = new JTextField(22);
            JTextField user = new JTextField(22);
            JPasswordField password = new JPasswordField(22);
            PaneKit.focusWhenShown(host);
            JPanel form = PaneKit.column();
            form.add(PaneKit.stretch(new JLabel("Server"), new JComponent[] {host}));
            form.add(PaneKit.stretch(new JLabel("User"), new JComponent[] {user}));
            form.add(PaneKit.stretch(new JLabel("Password"), new JComponent[] {password}));
            if (JOptionPane.showConfirmDialog(table, form, "Add Login", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            char[] pw = password.getPassword();
            try {
                HttpLogins.add(app.settings, host.getText(), user.getText(), pw);
                reload.run();
            } catch (RuntimeException e) {
                JOptionPane.showMessageDialog(table, e.getMessage(), "Add Login", JOptionPane.WARNING_MESSAGE);
            } finally {
                java.util.Arrays.fill(pw, '\0');
            }
        });
        JButton remove = PaneKit.command("Remove", "delete", () -> {
            int r = table.getSelectedRow();
            List<HttpLogins.Login> all = HttpLogins.list(app.settings);
            if (r >= 0 && r < all.size()) {
                HttpLogins.remove(app.settings, all.get(r).host());
                reload.run();
            }
        });
        reload.run();
        JPanel body = new JPanel(new BorderLayout(0, 6));
        body.add(PaneKit.row(add, remove), BorderLayout.NORTH);
        JScrollPane list = new JScrollPane(table);
        list.setPreferredSize(new java.awt.Dimension(420, 200));
        body.add(list, BorderLayout.CENTER);
        body.add(PaneKit.hint("Passwords are kept in " + app.settings.keysWhere() + ". Map layers and Data Sync"
            + " send them to the matching server.", 400), BorderLayout.SOUTH);
        JOptionPane.showMessageDialog(parent, body, "Cached HTTP Authorizations", JOptionPane.PLAIN_MESSAGE);
    }
}
