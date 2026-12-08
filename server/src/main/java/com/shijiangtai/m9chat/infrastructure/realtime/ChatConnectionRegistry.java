package com.shijiangtai.m9chat.infrastructure.realtime;

import com.shijiangtai.m9chat.application.port.ChatPresencePort;
import com.shijiangtai.m9chat.application.port.ChatRealtimePort;
import com.shijiangtai.m9chat.application.view.ChatMessageView;
import com.shijiangtai.m9chat.domain.ChatConversation;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.ObjectMapper;

/** In-process account → WebSocket sessions registry; also the online-presence source. */
@Component
public class ChatConnectionRegistry implements ChatRealtimePort, ChatPresencePort {

    private static final Logger log = LoggerFactory.getLogger(ChatConnectionRegistry.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_SIZE = 64 * 1024;

    private final ObjectMapper objectMapper;
    private final Map<UUID, Set<WebSocketSession>> sessions = new ConcurrentHashMap<>();

    public ChatConnectionRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void register(UUID accountId, WebSocketSession session) {
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(
                session, SEND_TIME_LIMIT_MS, BUFFER_SIZE);
        sessions.computeIfAbsent(accountId, key -> ConcurrentHashMap.newKeySet()).add(safe);
        log.debug("chat_ws_registered account={} session={}", accountId, session.getId());
    }

    public void unregister(UUID accountId, String sessionId) {
        Set<WebSocketSession> accountSessions = sessions.get(accountId);
        if (accountSessions == null) {
            return;
        }
        accountSessions.removeIf(session -> session.getId().equals(sessionId));
        if (accountSessions.isEmpty()) {
            sessions.remove(accountId);
        }
        log.debug("chat_ws_unregistered account={} session={}", accountId, sessionId);
    }

    public void sendRaw(UUID accountId, String payload) {
        Set<WebSocketSession> accountSessions = sessions.get(accountId);
        if (accountSessions == null || accountSessions.isEmpty()) {
            return;
        }
        for (WebSocketSession session : accountSessions) {
            send(session, payload);
        }
    }

    @Override
    public void messageCreated(
            ChatConversation conversation,
            ChatMessageView message,
            Map<UUID, Integer> unreadByAccount) {
        for (Map.Entry<UUID, Integer> entry : unreadByAccount.entrySet()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("type", "message.created");
            payload.put("conversation_id", conversation.id().toString());
            payload.put("message", message);
            payload.put("unread_count", entry.getValue());
            sendRaw(entry.getKey(), toJson(payload));
        }
    }

    @Override
    public void conversationRead(UUID conversationId, UUID readerAccountId, UUID peerAccountId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "conversation.read");
        payload.put("conversation_id", conversationId.toString());
        payload.put("reader_account_id", readerAccountId.toString());
        sendRaw(peerAccountId, toJson(payload));
    }

    @Override
    public boolean isOnline(UUID accountId) {
        Set<WebSocketSession> accountSessions = sessions.get(accountId);
        return accountSessions != null && !accountSessions.isEmpty();
    }

    private void send(WebSocketSession session, String payload) {
        try {
            if (session.isOpen()) {
                session.sendMessage(new TextMessage(payload));
            }
        } catch (IOException | RuntimeException exception) {
            log.warn("chat_ws_send_failed session={} cause={}",
                    session.getId(), exception.getClass().getSimpleName());
            try {
                session.close();
            } catch (IOException ignored) {
                // already gone
            }
        }
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("failed to serialize chat event", exception);
        }
    }
}
