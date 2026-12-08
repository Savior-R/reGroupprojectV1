package com.shijiangtai.m9chat.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Stored system notification. Message notifications are derived from unread conversations. */
public record ChatNotification(
        UUID id,
        UUID schoolId,
        UUID recipientAccountId,
        String type,
        String title,
        String body,
        String link,
        Instant readAt,
        Instant createdAt) {

    public ChatNotification {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(schoolId, "schoolId");
        Objects.requireNonNull(recipientAccountId, "recipientAccountId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(createdAt, "createdAt");
        if (!"system".equals(type)) {
            throw new IllegalArgumentException("only system notifications are stored");
        }
    }

    public boolean read() {
        return readAt != null;
    }
}
