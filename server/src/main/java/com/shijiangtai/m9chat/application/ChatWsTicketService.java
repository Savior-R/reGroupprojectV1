package com.shijiangtai.m9chat.application;

import com.shijiangtai.m9chat.application.port.ChatTicketStore;
import com.shijiangtai.m9chat.application.view.ChatWsTicketView;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Issues and consumes one-time tickets for the chat WebSocket. */
@Service
public class ChatWsTicketService {

    public static final Duration TICKET_TTL = Duration.ofSeconds(30);

    private final ChatTicketStore store;
    private final ClockProvider clock;

    public ChatWsTicketService(ChatTicketStore store, ClockProvider clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ChatWsTicketView issue(CurrentUser me) {
        String ticket = store.issue(me.accountId().value(), TICKET_TTL);
        return new ChatWsTicketView(ticket, clock.now().plus(TICKET_TTL));
    }

    public UUID consume(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            throw invalidTicket();
        }
        Optional<UUID> accountId = store.consume(ticket);
        return accountId.orElseThrow(ChatWsTicketService::invalidTicket);
    }

    private static DomainException invalidTicket() {
        return new DomainException(ErrorCode.WS_TICKET_INVALID, "WebSocket ticket 无效");
    }
}
