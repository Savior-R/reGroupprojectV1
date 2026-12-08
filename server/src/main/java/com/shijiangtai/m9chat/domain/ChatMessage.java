package com.shijiangtai.m9chat.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A persisted text message. {@code clientMessageId} makes retries idempotent. */
public record ChatMessage(
        UUID id,
        UUID conversationId,
        UUID senderAccountId,
        String clientMessageId,
        String body,
        Instant createdAt) {

    public static final int MAX_BODY_LENGTH = 2000;

    public ChatMessage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(conversationId, "conversationId");
        Objects.requireNonNull(senderAccountId, "senderAccountId");
        Objects.requireNonNull(clientMessageId, "clientMessageId");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(createdAt, "createdAt");
        if (clientMessageId.isBlank() || clientMessageId.length() > 64) {
            throw new IllegalArgumentException("clientMessageId must be 1-64 characters");
        }
        if (body.isBlank() || body.length() > MAX_BODY_LENGTH) {
            throw new IllegalArgumentException("body must be 1-2000 characters");
        }
    }
}
