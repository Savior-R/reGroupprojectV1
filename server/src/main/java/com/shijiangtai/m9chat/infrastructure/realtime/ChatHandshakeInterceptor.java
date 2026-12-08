package com.shijiangtai.m9chat.infrastructure.realtime;

import com.shijiangtai.m9chat.application.ChatWsTicketService;
import com.shijiangtai.shared.domain.DomainException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/** Validates the one-time ticket for /ws/v1/chat and stores the account id in the session. */
@Component
public class ChatHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_ACCOUNT_ID = "m9.chat.account_id";
    public static final String ATTR_AUTH_ERROR = "m9.chat.auth_error";

    private final ChatWsTicketService ticketService;

    public ChatHandshakeInterceptor(ChatWsTicketService ticketService) {
        this.ticketService = Objects.requireNonNull(ticketService, "ticketService");
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
        String ticket = UriComponentsBuilder.fromUri(request.getURI())
                .build()
                .getQueryParams()
                .getFirst("ticket");
        try {
            UUID accountId = ticketService.consume(ticket);
            attributes.put(ATTR_ACCOUNT_ID, accountId);
        } catch (DomainException exception) {
            attributes.put(ATTR_AUTH_ERROR, "invalid_ticket");
        }
        // Always complete the handshake so the handler can send close code 4001.
        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception) {
        // no-op
    }
}
