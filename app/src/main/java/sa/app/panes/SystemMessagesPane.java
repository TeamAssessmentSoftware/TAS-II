package sa.app.panes;

import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import sa.app.AppContext;
import sa.app.SystemMessages;
import sa.app.ui.Theme;

/** Console of the app's notifications, warnings and errors, as TAKX's System Messages panel shows them. */
public final class SystemMessagesPane {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT)
        .withZone(ZoneId.systemDefault());
    private static final Color WARN_COLOR = new Color(0xFFFF00);
    private static final Color ERROR_COLOR = new Color(0xFF4400);

    private SystemMessagesPane() {
    }

    public static JComponent create(AppContext app) {
        DefaultListModel<SystemMessages.Message> model = new DefaultListModel<>();
        JList<SystemMessages.Message> list = new JList<>(model);
        list.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.round(Theme.size(12f))));
        list.setBackground(Theme.palette().chrome());
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected,
                                                          boolean focus) {
                SystemMessages.Message m = (SystemMessages.Message) value;
                String text = TIME.format(m.at()) + " " + m.text() + (m.cause() == null ? "" : "  Threw Exception: "
                    + m.cause());
                super.getListCellRendererComponent(l, text, index, selected, false);
                if (!selected) {
                    setForeground(switch (m.level()) {
                        case ERROR -> ERROR_COLOR;
                        case WARN -> WARN_COLOR;
                        default -> Color.WHITE;
                    });
                }
                setBorder(BorderFactory.createEmptyBorder(1, 6, 1, 6));
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        Runnable refresh = () -> {
            model.clear();
            AppContext.SYSTEM.all().forEach(model::addElement);
            if (!model.isEmpty()) {
                list.ensureIndexIsVisible(model.size() - 1);
            }
        };
        AppContext.SYSTEM.addListener(() -> SwingUtilities.invokeLater(refresh));
        refresh.run();
        return scroll;
    }
}
