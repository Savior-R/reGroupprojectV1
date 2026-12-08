package com.shijiangtai.m9chat.application.port;

import com.shijiangtai.m9chat.domain.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChatMessageRepository {

    Optional<ChatMessage> findByClientId(UUID conversationId, UUID senderAccountId, String clientId);

    ChatMessage insert(ChatMessage message);

    /** Returns ascending messages older than {@code before} (or the latest page when null). */
    List<ChatMessage> findPage(UUID conversationId, Instant before, int limitPlusOne);

    int countUnread(UUID conversationId, UUID accountId);

    int countUnreadTotal(UUID accountId);
}
