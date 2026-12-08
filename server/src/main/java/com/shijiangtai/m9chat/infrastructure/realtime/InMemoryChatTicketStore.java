package com.shijiangtai.m9chat.infrastructure.realtime;

import com.shijiangtai.m9chat.application.port.ChatTicketStore;
import com.shijiangtai.shared.application.ClockProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Single-instance ticket store; move to Redis when the app runs more than one replica. */
@Component
public class InMemoryChatTicketStore implements ChatTicketStore {

    private final ClockProvider clock;
    private final Map<String, StoredTicket> tickets = new ConcurrentHashMap<>();

    public InMemoryChatTicketStore(ClockProvider clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String issue(UUID accountId, Duration ttl) {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        String ticket = UUID.randomUUID().toString();
        tickets.put(ticket, new StoredTicket(accountId, clock.now().plus(ttl)));
        return ticket;
    }

    @Override
    public Optional<UUID> consume(String ticket) {
        if (ticket == null) {
            return Optional.empty();
        }
        StoredTicket stored = tickets.remove(ticket);
        if (stored == null || !clock.now().isBefore(stored.expiresAt())) {
            return Optional.empty();
        }
        return Optional.of(stored.accountId());
    }

    private record StoredTicket(UUID accountId, Instant expiresAt) {
    }
}
