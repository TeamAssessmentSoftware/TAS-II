package sa.app.panes;

import java.awt.BorderLayout;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import sa.app.AppContext;
import sa.app.comms.ChatLog;
import sa.app.ui.PaneKit;
import sa.core.cot.GeoChat;

/**
 * The Chats pane: conversations on top (All Chat Rooms and anyone who wrote to us), the chosen one's
 * messages below with a line to answer in. Messages go out as GeoChat, so ATAK, WinTAK and TAKX file them
 * in the same conversation.
 */
public final class ChatsPane {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private ChatsPane() {
    }

    public static JComponent create(AppContext app) {
        ChatLog log = app.comms.chat();
        DefaultListModel<String> ids = new DefaultListModel<>();
        JList<String> list = new JList<>(ids);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((l, id, index, selected, focus) -> {
            List<GeoChat.Message> m = log.messages(id);
            String last = m.isEmpty() ? "" : "  ·  " + m.get(m.size() - 1).senderCallsign() + ": "
                + m.get(m.size() - 1).text();
            javax.swing.JLabel c = new javax.swing.JLabel(log.name(id) + last);
            c.setOpaque(true);
            c.setBorder(javax.swing.BorderFactory.createEmptyBorder(4, 6, 4, 6));
            c.setBackground(selected ? l.getSelectionBackground() : l.getBackground());
            c.setForeground(selected ? l.getSelectionForeground() : l.getForeground());
            return c;
        });

        JTextArea messages = new JTextArea();
        messages.setEditable(false);
        messages.setLineWrap(true);
        messages.setWrapStyleWord(true);
        JTextField input = new JTextField();
        input.putClientProperty("JTextField.placeholderText", "Message");
        JButton send = new JButton("Send");
        // New Chat lists the users we can hear, as TAKX's does, and opens a direct conversation with one
        JButton newChat = PaneKit.command("New Chat", "person", () -> {
            java.util.List<sa.app.model.MapItem> users = app.store.all().stream()
                .filter(i -> i.kind() == sa.app.model.MapItem.Kind.CONTACT).toList();
            if (users.isEmpty()) {
                app.notify("No other users heard yet");
                return;
            }
            Object pick = javax.swing.JOptionPane.showInputDialog(list, "Chat with", "New Chat",
                javax.swing.JOptionPane.PLAIN_MESSAGE, null, users.stream().map(sa.app.model.MapItem::title).toArray(),
                null);
            users.stream().filter(u -> u.title().equals(pick)).findFirst().ifPresent(u -> {
                log.open(u.uid(), u.title());
                list.setSelectedValue(u.uid(), true);
            });
        });

        Runnable showMessages = () -> {
            String id = list.getSelectedValue();
            StringBuilder sb = new StringBuilder();
            if (id != null) {
                for (GeoChat.Message m : log.messages(id)) {
                    sb.append(TIME.format(m.time())).append("  ").append(m.senderCallsign()).append(": ")
                        .append(m.text()).append('\n');
                }
            }
            messages.setText(sb.toString());
            messages.setCaretPosition(messages.getDocument().getLength());
            send.setEnabled(id != null);
        };
        Runnable refresh = () -> {
            String keep = list.getSelectedValue();
            ids.clear();
            log.conversationIds().forEach(ids::addElement);
            list.setSelectedValue(keep == null ? GeoChat.ALL_CHAT_ROOMS : keep, true);
            list.repaint();
            showMessages.run();
        };
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showMessages.run();
            }
        });
        Runnable sendNow = () -> {
            String id = list.getSelectedValue();
            String text = input.getText().trim();
            if (id != null && !text.isEmpty()) {
                app.comms.sendChat(id, log.name(id), text);
                input.setText("");
            }
        };
        send.addActionListener(e -> sendNow.run());
        input.addActionListener(e -> sendNow.run());
        log.addListener(refresh);
        refresh.run();

        JPanel answer = new JPanel(new BorderLayout(4, 0));
        answer.setOpaque(false);
        answer.add(input, BorderLayout.CENTER);
        answer.add(send, BorderLayout.EAST);
        JPanel conversation = new JPanel(new BorderLayout(0, 4));
        conversation.setOpaque(false);
        conversation.add(new JScrollPane(messages), BorderLayout.CENTER);
        conversation.add(answer, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(list), conversation);
        split.setResizeWeight(0.3);
        split.setBorder(null);
        return PaneKit.pane(PaneKit.toolbar(newChat), split);
    }
}
