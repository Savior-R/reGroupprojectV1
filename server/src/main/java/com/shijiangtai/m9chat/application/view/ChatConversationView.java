package com.shijiangtai.m9chat.application.view;

import java.time.Instant;
import java.util.UUID;

/** Conversation row in the message center. */
public record ChatConversationView(
        UUID id,
        ChatContactView peer,
        UUID courseId,
        String courseName,
        ChatMessageView lastMessage,
        Instant lastMessageAt,
        int unreadCount) {
}
