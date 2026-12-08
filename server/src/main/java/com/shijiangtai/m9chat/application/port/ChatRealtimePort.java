package com.shijiangtai.m9chat.application.port;

import com.shijiangtai.m9chat.application.view.ChatMessageView;
import com.shijiangtai.m9chat.domain.ChatConversation;
import java.util.Map;
import java.util.UUID;

public interface ChatRealtimePort {

    void messageCreated(
            ChatConversation conversation,
            ChatMessageView message,
            Map<UUID, Integer> unreadByAccount);

    void conversationRead(UUID conversationId, UUID readerAccountId, UUID peerAccountId);
}
