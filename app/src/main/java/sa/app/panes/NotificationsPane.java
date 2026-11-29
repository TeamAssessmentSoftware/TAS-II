package sa.app.panes;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ListCellRenderer;
import sa.app.AppContext;
import sa.app.ui.Icons;
import sa.app.ui.PaneKit;
import sa.app.ui.Theme;

/** Notification history as TAKX's Notifications pane shows it, newest first. */
public final class NotificationsPane {

    private static final DateTimeFormatter TODAY = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter EARLIER = DateTimeFormatter.ofPattern("MMM d", Locale.ROOT);

    private NotificationsPane() {
    }

    public static JComponent create(AppContext app) {
        DefaultListModel<AppContext.Note> model = new DefaultListModel<>();
        JList<AppContext.Note> list = new JList<>(model);
        list.setCellRenderer(new Card());
        list.setBackground(Theme.palette().background());
        Runnable refresh = () -> {
            model.clear();
            app.notes().forEach(model::addElement);
        };
        app.addNoteListener(refresh);
        refresh.run();

        JLabel header = new JLabel("Timeline");
        header.setFont(header.getFont().deriveFont(Font.BOLD));
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 4));
        top.add(header, BorderLayout.WEST);
        top.add(PaneKit.command("Clear all", null, app::clearNotes), BorderLayout.EAST);

        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        return PaneKit.pane(top, scroll);
    }

    /** Icon by type, the wrapped message and its time, one card per notification. */
    private static final class Card extends JPanel implements ListCellRenderer<AppContext.Note> {
        private final JLabel icon = new JLabel();
        private final JTextArea text = new JTextArea();
        private final JLabel time = new JLabel();

        Card() {
            super(new BorderLayout(8, 0));
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.palette().line()),
                BorderFactory.createEmptyBorder(8, 8, 8, 8)));
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setOpaque(false);
            text.setEditable(false);
            icon.setVerticalAlignment(JLabel.TOP);
            time.setVerticalAlignment(JLabel.TOP);
            time.setForeground(Theme.palette().textDim());
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
            add(time, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends AppContext.Note> list, AppContext.Note n,
                                                      int index, boolean selected, boolean focus) {
            icon.setIcon(Icons.get(iconFor(n.type()), 18, colorFor(n.type())));
            text.setText(n.text());
            text.setFont(list.getFont());
            text.setForeground(list.getForeground());
            var local = n.at().atZone(ZoneId.systemDefault());
            time.setText(local.toLocalDate().equals(LocalDate.now()) ? TODAY.format(local) : EARLIER.format(local));
            int width = Math.max(120, list.getWidth() - 80);
            text.setSize(width, Short.MAX_VALUE);
            setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            return this;
        }
    }

    /** Icon name for a notification type. */
    public static String iconName(AppContext.NoteType type) {
        return iconFor(type);
    }

    /** Color for a notification type. */
    public static Color colorOf(AppContext.NoteType type) {
        return colorFor(type);
    }

    static String iconFor(AppContext.NoteType type) {
        return switch (type) {
            case SUCCESS -> "check_circle";
            case WARNING -> "warning";
            case ERROR -> "error";
            default -> "info";
        };
    }

    static Color colorFor(AppContext.NoteType type) {
        return switch (type) {
            case SUCCESS -> Theme.palette().ok();
            case WARNING -> new Color(0xF2B233);
            case ERROR -> Theme.palette().alert();
            default -> new Color(0x4FA3E0);
        };
    }
}
