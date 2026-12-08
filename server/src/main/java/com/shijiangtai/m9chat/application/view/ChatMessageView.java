package com.shijiangtai.m9chat.application.view;

import java.time.Instant;
import java.util.UUID;

/** Message DTO. {@code read} is true for own messages the peer has read, and for incoming messages. */
public record ChatMessageView(
        UUID id,
        UUID conversationId,
        UUID senderAccountId,
        String body,
        Instant createdAt,
        boolean read) {
}
