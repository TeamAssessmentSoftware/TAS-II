package sa.app.panes;

import java.awt.BorderLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import sa.app.AppContext;
import sa.app.model.MapItem;
import sa.app.ui.PaneKit;

/** TAK users heard on the mesh or through a server. */
public final class ContactsPane {

    private ContactsPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();
        JPanel body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        ItemList list = new ItemList(app, i -> i.kind() == MapItem.Kind.CONTACT);
        JLabel empty = PaneKit.hint("No contacts yet. Turn on the mesh or connect to a TAK server under Connections.");
        body.add(list, BorderLayout.CENTER);
        body.add(empty, BorderLayout.SOUTH);
        empty.setVisible(list.itemCount() == 0);
        app.store.addListener((item, removed) -> empty.setVisible(list.itemCount() == 0));
        stack.add(new PaneKit.Section("TAK Contacts", body));
        return stack.scroller();
    }
}
