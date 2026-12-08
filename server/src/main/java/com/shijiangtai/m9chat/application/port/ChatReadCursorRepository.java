package com.shijiangtai.m9chat.application.port;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ChatReadCursorRepository {

    Optional<Instant> findLastRead(UUID conversationId, UUID accountId);

    void markRead(UUID conversationId, UUID accountId, Instant at);

    void markAllRead(UUID accountId, Instant at);
}
