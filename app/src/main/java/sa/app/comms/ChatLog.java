package sa.app.comms;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import sa.core.cot.GeoChat;

/** Chat conversations seen this session, for the Chats pane. */
public final class ChatLog {

    private final Map<String, List<GeoChat.Message>> conversations = new LinkedHashMap<>();
    private final Map<String, String> names = new LinkedHashMap<>();
    private final Set<String> seen = new HashSet<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public ChatLog() {
        conversations.put(GeoChat.ALL_CHAT_ROOMS, new ArrayList<>());
        names.put(GeoChat.ALL_CHAT_ROOMS, GeoChat.ALL_CHAT_ROOMS);
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    /** Files a message under its conversation. */
    public void add(GeoChat.Message m, String selfUid) {
        if (!seen.add(m.messageId())) {
            return;
        }
        String key = m.conversationId();
        String name = m.room();
        if (!GeoChat.ALL_CHAT_ROOMS.equals(key) && key.equals(selfUid)) {
            key = m.senderUid();
            name = m.senderCallsign();
        }
        conversations.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        names.putIfAbsent(key, name);
        listeners.forEach(Runnable::run);
    }

    /** Opens an empty conversation with a user unless one exists. */
    public void open(String uid, String callsign) {
        if (!conversations.containsKey(uid)) {
            conversations.put(uid, new ArrayList<>());
            names.put(uid, callsign);
            listeners.forEach(Runnable::run);
        }
    }

    public List<String> conversationIds() {
        return List.copyOf(conversations.keySet());
    }

    public String name(String conversationId) {
        return names.getOrDefault(conversationId, conversationId);
    }

    public List<GeoChat.Message> messages(String conversationId) {
        return List.copyOf(conversations.getOrDefault(conversationId, List.of()));
    }
}
