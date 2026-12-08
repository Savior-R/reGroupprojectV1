package com.shijiangtai.m9chat.infrastructure.realtime;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Push-only WebSocket: clients send ping, send messages through REST. */
@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketHandler.class);
    private static final CloseStatus UNAUTHORIZED = new CloseStatus(4001, "unauthorized");

    private final ChatConnectionRegistry registry;
    private final ObjectMapper objectMapper;

    public ChatWebSocketHandler(ChatConnectionRegistry registry, ObjectMapper objectMapper) {
        this.registry = registry;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        UUID accountId = accountId(session);
        if (accountId == null) {
            session.close(UNAUTHORIZED);
            return;
        }
        registry.register(accountId, session);
        Map<String, Object> connected = new LinkedHashMap<>();
        connected.put("type", "connected");
        connected.put("account_id", accountId.toString());
        registry.sendRaw(accountId, objectMapper.writeValueAsString(connected));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        UUID accountId = accountId(session);
        if (accountId == null) {
            session.close(UNAUTHORIZED);
            return;
        }
        String type = messageType(message.getPayload());
        if ("ping".equals(type)) {
            registry.sendRaw(accountId, "{\"type\":\"pong\"}");
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        UUID accountId = accountId(session);
        if (accountId != null) {
            registry.unregister(accountId, session.getId());
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("chat_ws_transport_error session={} cause={}",
                session.getId(), exception.getClass().getSimpleName());
        UUID accountId = accountId(session);
        if (accountId != null) {
            registry.unregister(accountId, session.getId());
        }
        try {
            session.close(CloseStatus.SERVER_ERROR);
        } catch (IOException ignored) {
            // already gone
        }
    }

    private UUID accountId(WebSocketSession session) {
        Object value = session.getAttributes().get(ChatHandshakeInterceptor.ATTR_ACCOUNT_ID);
        return value instanceof UUID accountId ? accountId : null;
    }

    private String messageType(String payload) {
        try {
            JsonNode node = objectMapper.readTree(payload);
            JsonNode type = node.get("type");
            return type == null || type.isNull() ? "" : type.asString();
        } catch (RuntimeException exception) {
            return "";
        }
    }
}
