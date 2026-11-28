package sa.core.cot;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * GeoChat, the chat ATAK, WinTAK and TAKX share: one b-t-f event per message, written the way ATAK's
 * GeoChatService writes it so all of them file it in the same conversation. The Chats pane and Comms use it.
 */
public final class GeoChat {

    /** The conversation everyone on the network is in. */
    public static final String ALL_CHAT_ROOMS = "All Chat Rooms";

    public record Message(String messageId, String conversationId, String room, String senderUid,
                          String senderCallsign, String text, Instant time) {
    }

    private GeoChat() {
    }

    /** Chat messages, not their delivered and read receipts (b-t-f-d, b-t-f-r). */
    public static boolean isMessage(CotEvent e) {
        return "b-t-f".equals(e.type());
    }

    /** Anything in the chat family, receipts included, so it never ends up on the map. */
    public static boolean isChatTraffic(CotEvent e) {
        return e.type().startsWith("b-t-f");
    }

    /**
     * A message from us. {@code conversationId} is ALL_CHAT_ROOMS or the other user's uid for a direct
     * chat; {@code room} is what the conversation is called (All Chat Rooms or their callsign).
     */
    public static CotEvent message(CotBuilders.Identity me, String conversationId, String room, String text,
                                   double lat, double lon, Instant now) {
        String messageId = UUID.randomUUID().toString();
        List<XmlElement> d = new ArrayList<>();
        XmlElement group = XmlElement.of("chatgrp", ordered("uid0", me.uid(), "uid1", conversationId,
            "id", conversationId));
        d.add(new XmlElement("__chat", ordered("parent", "RootContactGroup", "groupOwner", "false",
            "messageId", messageId, "chatroom", room, "id", conversationId, "senderCallsign", me.callsign()),
            List.of(group), ""));
        d.add(XmlElement.of("link", ordered("uid", me.uid(), "type", "a-f-G-U-C", "relation", "p-p")));
        d.add(new XmlElement("remarks", ordered("source", "BAO.F.ATAK." + me.uid(), "to", conversationId,
            "time", CotXml.formatTime(now)), List.of(), text));
        // a TAK Server sends an event with marti destinations to those users only, so a direct chat stays private
        if (!ALL_CHAT_ROOMS.equals(conversationId)) {
            d.add(new XmlElement("marti", Map.of(), List.of(XmlElement.of("dest", ordered("callsign", room)),
                XmlElement.of("dest", ordered("uid", conversationId))), ""));
        }
        return new CotEvent("GeoChat." + me.uid() + "." + conversationId + "." + messageId, "b-t-f", "h-g-i-g-o",
            now, now, now.plus(Duration.ofDays(1)), lat, lon, CotEvent.UNKNOWN, CotEvent.UNKNOWN,
            CotEvent.UNKNOWN, new XmlElement("detail", Map.of(), d, ""), null, null, null);
    }

    /** The message in a b-t-f event, or empty for anything else or a message missing its text. */
    public static Optional<Message> read(CotEvent e) {
        if (!isMessage(e)) {
            return Optional.empty();
        }
        Optional<XmlElement> chat = e.detailChild("__chat");
        Optional<XmlElement> remarks = e.detailChild("remarks");
        if (chat.isEmpty() || remarks.isEmpty()) {
            return Optional.empty();
        }
        XmlElement c = chat.get();
        String conversation = nonBlank(c.attr("id"), ALL_CHAT_ROOMS);
        String room = nonBlank(c.attr("chatroom"), conversation);
        String sender = e.detailChild("link").map(l -> l.attr("uid"))
            .or(() -> c.child("chatgrp").map(g -> g.attr("uid0"))).orElse("");
        String messageId = nonBlank(c.attr("messageId"), e.uid());
        return Optional.of(new Message(messageId, conversation, room, sender,
            nonBlank(c.attr("senderCallsign"), sender), remarks.get().text(), e.time()));
    }

    private static String nonBlank(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s;
    }

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
