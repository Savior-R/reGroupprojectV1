package com.shijiangtai.m9chat.application.view;

import java.time.Instant;
import java.util.UUID;

/** Notification item in the header notification center. */
public record NotificationView(
        String id,
        String type,
        String title,
        String body,
        String link,
        Instant createdAt,
        boolean read,
        Integer unreadCount,
        UUID conversationId,
        UUID actorAccountId,
        String actorName,
        String actorInitial) {

    public static NotificationView system(
            UUID id, String title, String body, String link, Instant createdAt, boolean read) {
        return new NotificationView(
                id.toString(), "system", title, body, link, createdAt, read, null,
                null, null, null, null);
    }
}
