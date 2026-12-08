package com.shijiangtai.m9chat.application;

import com.shijiangtai.m9chat.application.port.NotificationRepository;
import com.shijiangtai.m9chat.application.view.ChatConversationView;
import com.shijiangtai.m9chat.application.view.NotificationListView;
import com.shijiangtai.m9chat.application.view.NotificationSummaryView;
import com.shijiangtai.m9chat.application.view.NotificationView;
import com.shijiangtai.m9chat.domain.ChatNotification;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Notification center read model: unread conversations are message notifications; the
 * {@code m9_chat.notifications} table stores system notifications.
 */
@Service
public class NotificationApplicationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationApplicationService.class);
    private static final int MAX_LIMIT = 100;
    private static final int PREVIEW_LENGTH = 80;
    private static final String MESSAGE_PREFIX = "message:";

    private final ChatApplicationService chat;
    private final NotificationRepository notifications;
    private final ClockProvider clock;

    public NotificationApplicationService(
            ChatApplicationService chat,
            NotificationRepository notifications,
            ClockProvider clock) {
        this.chat = Objects.requireNonNull(chat, "chat");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional(readOnly = true)
    public NotificationListView list(CurrentUser me, int limit) {
        int effectiveLimit = limit <= 0 ? 30 : Math.min(limit, MAX_LIMIT);
        List<ChatConversationView> conversations =
                chat.listConversations(me).items().stream()
                        .filter(item -> item.unreadCount() > 0)
                        .toList();

        List<NotificationView> items = new ArrayList<>();
        int messageUnread = 0;
        for (ChatConversationView conversation : conversations) {
            messageUnread += conversation.unreadCount();
            String body = conversation.lastMessage() == null
                    ? "新会话"
                    : preview(conversation.lastMessage().body());
            items.add(new NotificationView(
                    MESSAGE_PREFIX + conversation.id(),
                    "message",
                    conversation.peer().username(),
                    body,
                    "/messages?conversation=" + conversation.id(),
                    conversation.lastMessageAt(),
                    false,
                    conversation.unreadCount(),
                    conversation.id(),
                    conversation.peer().accountId(),
                    conversation.peer().username(),
                    initial(conversation.peer().username())));
        }

        List<ChatNotification> stored = notifications.listForAccount(
                me.accountId().value(), effectiveLimit);
        stored.stream()
                .map(notification -> NotificationView.system(
                        notification.id(),
                        notification.title(),
                        notification.body(),
                        notification.link(),
                        notification.createdAt(),
                        notification.read()))
                .forEach(items::add);

        items.sort(Comparator.comparing(
                NotificationView::createdAt,
                Comparator.nullsLast(Comparator.reverseOrder())));
        List<NotificationView> limited = items.size() > effectiveLimit
                ? items.subList(0, effectiveLimit) : items;
        int systemUnread = notifications.countUnread(me.accountId().value());
        return new NotificationListView(
                List.copyOf(limited), messageUnread, systemUnread, messageUnread + systemUnread);
    }

    @Transactional(readOnly = true)
    public NotificationSummaryView unreadCount(CurrentUser me) {
        int messageUnread = chat.messageUnread(me);
        int systemUnread = notifications.countUnread(me.accountId().value());
        return new NotificationSummaryView(
                messageUnread, systemUnread, messageUnread + systemUnread);
    }

    @Transactional
    public void markAllRead(CurrentUser me) {
        Instant now = clock.now();
        chat.markAllRead(me);
        notifications.markAllRead(me.accountId().value(), now);
        log.info("chat_notifications_read_all account={}", me.accountId().value());
    }

    @Transactional
    public void markRead(CurrentUser me, String notificationId) {
        if (notificationId == null || notificationId.isBlank()) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "通知不存在");
        }
        if (notificationId.startsWith(MESSAGE_PREFIX)) {
            UUID conversationId;
            try {
                conversationId = UUID.fromString(
                        notificationId.substring(MESSAGE_PREFIX.length()));
            } catch (IllegalArgumentException exception) {
                throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "通知不存在");
            }
            chat.markRead(me, conversationId);
            return;
        }
        UUID id;
        try {
            id = UUID.fromString(notificationId);
        } catch (IllegalArgumentException exception) {
            throw new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "通知不存在");
        }
        notifications.markRead(id, me.accountId().value(), clock.now());
    }

    private static String preview(String body) {
        if (body == null) {
            return "";
        }
        String trimmed = body.trim();
        return trimmed.length() <= PREVIEW_LENGTH
                ? trimmed
                : trimmed.substring(0, PREVIEW_LENGTH) + "…";
    }

    private static String initial(String name) {
        return name == null || name.isBlank() ? "?" : name.substring(0, 1);
    }
}
