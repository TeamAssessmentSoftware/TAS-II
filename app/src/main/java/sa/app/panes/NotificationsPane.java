package sa.app.panes;

import java.awt.BorderLayout;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import sa.app.AppContext;
import sa.app.ui.PaneKit;

/** Messages the app raised: layer failures, new contacts, connection changes. */
public final class NotificationsPane {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC);

    private NotificationsPane() {
    }

    public static JComponent create(AppContext app) {
        PaneKit.Stack stack = new PaneKit.Stack();
        DefaultListModel<String> model = new DefaultListModel<>();
        JList<String> list = new JList<>(model);
        list.setVisibleRowCount(16);
        Runnable refresh = () -> {
            model.clear();
            app.notes().forEach(n -> model.addElement(TIME.format(n.at()) + "  " + n.text()));
        };
        app.addNoteListener(refresh);
        refresh.run();
        JPanel body = new JPanel(new BorderLayout());
        body.setOpaque(false);
        body.add(list, BorderLayout.CENTER);
        body.add(PaneKit.row(PaneKit.command("Clear", "delete", app::clearNotes)), BorderLayout.SOUTH);
        stack.add(new PaneKit.Section("Notifications", body));
        return stack.scroller();
    }
}
