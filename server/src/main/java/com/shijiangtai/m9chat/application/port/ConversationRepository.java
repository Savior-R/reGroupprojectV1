package com.shijiangtai.m9chat.application.port;

import com.shijiangtai.m9chat.domain.ChatConversation;
import com.shijiangtai.m9chat.domain.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository {

    Optional<ChatConversation> findById(UUID id);

    Optional<ChatConversation> findByPair(UUID schoolId, UUID userLow, UUID userHigh);

    /** Insert if absent; returns the persisted row (existing or new). */
    ChatConversation createIfAbsent(ChatConversation conversation);

    List<ConversationListRow> listForAccount(UUID accountId);

    void touchLastMessage(UUID conversationId, Instant at);

    record ConversationListRow(ChatConversation conversation, ChatMessage lastMessage, int unreadCount) {
    }
}
