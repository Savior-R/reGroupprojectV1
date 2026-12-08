package com.shijiangtai.m9chat.application.port;

import com.shijiangtai.m9chat.domain.ChatNotification;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface NotificationRepository {

    List<ChatNotification> listForAccount(UUID accountId, int limit);

    int countUnread(UUID accountId);

    int markAllRead(UUID accountId, Instant at);

    boolean markRead(UUID notificationId, UUID accountId, Instant at);

    void save(ChatNotification notification);
}
