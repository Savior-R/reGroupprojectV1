package com.shijiangtai.m9chat.application.port;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** One-time, short-lived WebSocket ticket store for /ws/v1/chat. */
public interface ChatTicketStore {

    String issue(UUID accountId, Duration ttl);

    Optional<UUID> consume(String ticket);
}
