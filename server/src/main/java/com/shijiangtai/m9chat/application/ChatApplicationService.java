package com.shijiangtai.m9chat.application;

import com.shijiangtai.m9chat.application.port.ChatDirectoryPort;
import com.shijiangtai.m9chat.application.port.ChatDirectoryPort.Contact;
import com.shijiangtai.m9chat.application.port.ChatDirectoryPort.DirectoryAccount;
import com.shijiangtai.m9chat.application.port.ChatDirectoryPort.SharedCourse;
import com.shijiangtai.m9chat.application.port.ChatMessageRepository;
import com.shijiangtai.m9chat.application.port.ChatPresencePort;
import com.shijiangtai.m9chat.application.port.ChatReadCursorRepository;
import com.shijiangtai.m9chat.application.port.ChatRealtimePort;
import com.shijiangtai.m9chat.application.port.ConversationRepository;
import com.shijiangtai.m9chat.application.port.ConversationRepository.ConversationListRow;
import com.shijiangtai.m9chat.application.view.ChatContactListView;
import com.shijiangtai.m9chat.application.view.ChatContactView;
import com.shijiangtai.m9chat.application.view.ChatContactView.SharedCourseView;
import com.shijiangtai.m9chat.application.view.ChatConversationListView;
import com.shijiangtai.m9chat.application.view.ChatConversationView;
import com.shijiangtai.m9chat.application.view.ChatMessageView;
import com.shijiangtai.m9chat.application.view.ChatOpenView;
import com.shijiangtai.m9chat.application.view.ChatThreadView;
import com.shijiangtai.m9chat.application.view.ChatWsTicketView;
import com.shijiangtai.m9chat.domain.ChatConversation;
import com.shijiangtai.m9chat.domain.ChatMessage;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * M9 1:1 chat use cases: contacts, conversations, messages, read cursors and ws tickets.
 *
 * <p>Resource checks live here; route-level RBAC is handled by the shared authorization manager.
 */
@Service
public class ChatApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ChatApplicationService.class);
    private static final int MAX_PAGE = 100;
    private static final int DEFAULT_PAGE = 50;

    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final ChatReadCursorRepository readCursors;
    private final ChatDirectoryPort directory;
    private final ChatRealtimePort realtime;
    private final ChatPresencePort presence;
    private final ChatWsTicketService ticketService;
    private final IdGenerator idGenerator;
    private final ClockProvider clock;

    public ChatApplicationService(
            ConversationRepository conversations,
            ChatMessageRepository messages,
            ChatReadCursorRepository readCursors,
            ChatDirectoryPort directory,
            ChatRealtimePort realtime,
            ChatPresencePort presence,
            ChatWsTicketService ticketService,
            IdGenerator idGenerator,
            ClockProvider clock) {
        this.conversations = Objects.requireNonNull(conversations, "conversations");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.readCursors = Objects.requireNonNull(readCursors, "readCursors");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.realtime = Objects.requireNonNull(realtime, "realtime");
        this.presence = Objects.requireNonNull(presence, "presence");
        this.ticketService = Objects.requireNonNull(ticketService, "ticketService");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional(readOnly = true)
    public ChatContactListView listContacts(CurrentUser me, String query, int limit) {
        int effectiveLimit = Math.max(1, Math.min(limit, 200));
        List<Contact> contacts = directory.findEligibleContacts(
                me.accountId().value(),
                me.schoolId().value(),
                isAdmin(me),
                query,
                effectiveLimit);
        return new ChatContactListView(contacts.stream()
                .map(contact -> contactView(contact.account(), contact.sharedCourses()))
                .toList());
    }

    @Transactional(readOnly = true)
    public ChatConversationListView listConversations(CurrentUser me) {
        List<ConversationListRow> rows = conversations.listForAccount(me.accountId().value());
        if (rows.isEmpty()) {
            return new ChatConversationListView(List.of());
        }
        List<UUID> peerIds = rows.stream()
                .map(row -> row.conversation().peerOf(me.accountId().value()))
                .distinct()
                .toList();
        Map<UUID, DirectoryAccount> accounts = directory.findAccounts(peerIds);
        Map<UUID, List<SharedCourse>> courses = isAdmin(me)
                ? Map.of()
                : directory.sharedCourses(me.accountId().value(), peerIds);
        return new ChatConversationListView(rows.stream()
                .map(row -> conversationView(row, me, accounts, courses))
                .toList());
    }

    @Transactional
    public ChatOpenView openConversation(CurrentUser me, UUID peerAccountId) {
        Objects.requireNonNull(peerAccountId, "peerAccountId");
        if (me.accountId().value().equals(peerAccountId)) {
            throw notEligible();
        }
        Contact contact = directory.findEligibleContact(
                        me.accountId().value(),
                        me.schoolId().value(),
                        isAdmin(me),
                        peerAccountId)
                .orElseThrow(ChatApplicationService::notEligible);

        UUID low = me.accountId().value().toString().compareTo(peerAccountId.toString()) < 0
                ? me.accountId().value() : peerAccountId;
        UUID high = low.equals(me.accountId().value()) ? peerAccountId : me.accountId().value();
        boolean created = conversations
                .findByPair(me.schoolId().value(), low, high)
                .isEmpty();
        Instant now = clock.now();
        ChatConversation conversation = conversations
                .findByPair(me.schoolId().value(), low, high)
                .orElseGet(() -> conversations.createIfAbsent(ChatConversation.create(
                        idGenerator.nextId(), me.schoolId().value(), low, high, now)));

        Map<UUID, DirectoryAccount> accounts =
                Map.of(contact.account().accountId(), contact.account());
        Map<UUID, List<SharedCourse>> courses =
                Map.of(contact.account().accountId(), contact.sharedCourses());
        ConversationListRow row = conversations.listForAccount(me.accountId().value()).stream()
                .filter(candidate -> candidate.conversation().id().equals(conversation.id()))
                .findFirst()
                .orElse(new ConversationListRow(conversation, null, 0));
        return new ChatOpenView(conversationView(row, me, accounts, courses), created);
    }

    @Transactional(readOnly = true)
    public ChatThreadView listMessages(
            CurrentUser me, UUID conversationId, Instant before, int limit) {
        ChatConversation conversation = requireParticipant(me, conversationId);
        int pageSize = limit <= 0 ? DEFAULT_PAGE : Math.min(limit, MAX_PAGE);
        List<ChatMessage> fetched = new ArrayList<>(
                messages.findPage(conversationId, before, pageSize + 1));
        boolean hasMore = fetched.size() > pageSize;
        if (hasMore) {
            fetched.removeFirst();
        }
        UUID peerId = conversation.peerOf(me.accountId().value());
        Instant peerRead = readCursors.findLastRead(conversationId, peerId).orElse(null);
        List<ChatMessageView> items = fetched.stream()
                .map(message -> messageView(message, me.accountId().value(), peerRead))
                .toList();
        return new ChatThreadView(items, hasMore);
    }

    @Transactional
    public ChatMessageView sendMessage(
            CurrentUser me, UUID conversationId, String rawBody, String rawClientMessageId) {
        ChatConversation conversation = requireParticipant(me, conversationId);
        String body = rawBody == null ? "" : rawBody.trim();
        if (body.isEmpty() || body.length() > ChatMessage.MAX_BODY_LENGTH) {
            throw new DomainException(
                    ErrorCode.CHAT_MESSAGE_INVALID,
                    "消息内容需为 1—2000 个字符",
                    Map.of("field", "body", "max_length", ChatMessage.MAX_BODY_LENGTH));
        }
        String clientMessageId = rawClientMessageId == null || rawClientMessageId.isBlank()
                ? UUID.randomUUID().toString() : rawClientMessageId.trim();
        if (clientMessageId.length() > 64) {
            throw new DomainException(
                    ErrorCode.CHAT_MESSAGE_INVALID,
                    "client_message_id 最长 64 个字符",
                    Map.of("field", "client_message_id", "max_length", 64));
        }

        ChatMessage existing = messages
                .findByClientId(conversationId, me.accountId().value(), clientMessageId)
                .orElse(null);
        if (existing != null) {
            return messageView(existing, me.accountId().value(), null);
        }

        Instant now = clock.now();
        ChatMessage message = new ChatMessage(
                idGenerator.nextId(),
                conversationId,
                me.accountId().value(),
                clientMessageId,
                body,
                now);
        ChatMessage saved = messages.insert(message);
        conversations.touchLastMessage(conversationId, now);
        readCursors.markRead(conversationId, me.accountId().value(), now);

        UUID peerId = conversation.peerOf(me.accountId().value());
        int peerUnread = messages.countUnread(conversationId, peerId);
        ChatMessageView view = messageView(saved, me.accountId().value(), null);
        realtime.messageCreated(
                conversation,
                view,
                Map.of(peerId, peerUnread, me.accountId().value(), 0));
        log.info("chat_message_sent conversation={} message={} sender={}",
                conversationId, saved.id(), me.accountId().value());
        return view;
    }

    @Transactional
    public void markRead(CurrentUser me, UUID conversationId) {
        ChatConversation conversation = requireParticipant(me, conversationId);
        Instant now = clock.now();
        readCursors.markRead(conversationId, me.accountId().value(), now);
        realtime.conversationRead(
                conversationId,
                me.accountId().value(),
                conversation.peerOf(me.accountId().value()));
    }

    @Transactional(readOnly = true)
    public ChatWsTicketView issueWsTicket(CurrentUser me) {
        return ticketService.issue(me);
    }

    @Transactional
    public void markAllRead(CurrentUser me) {
        readCursors.markAllRead(me.accountId().value(), clock.now());
    }

    /** Message unread total; the notification service adds system unread on top. */
    @Transactional(readOnly = true)
    public int messageUnread(CurrentUser me) {
        return messages.countUnreadTotal(me.accountId().value());
    }

    public ChatConversation requireParticipant(CurrentUser me, UUID conversationId) {
        return conversations.findById(conversationId)
                .filter(conversation -> conversation.includes(me.accountId().value()))
                .orElseThrow(() -> new DomainException(
                        ErrorCode.CHAT_CONVERSATION_NOT_FOUND, "会话不存在"));
    }

    private ChatConversationView conversationView(
            ConversationListRow row,
            CurrentUser me,
            Map<UUID, DirectoryAccount> accounts,
            Map<UUID, List<SharedCourse>> courses) {
        UUID peerId = row.conversation().peerOf(me.accountId().value());
        DirectoryAccount account = accounts.get(peerId);
        DirectoryAccount safeAccount = account == null
                ? new DirectoryAccount(peerId, "未知用户", "unknown", me.schoolId().value())
                : account;
        List<SharedCourse> shared = courses.getOrDefault(peerId, List.of());
        ChatMessageView lastMessage = row.lastMessage() == null
                ? null
                : new ChatMessageView(
                        row.lastMessage().id(),
                        row.conversation().id(),
                        row.lastMessage().senderAccountId(),
                        row.lastMessage().body(),
                        row.lastMessage().createdAt(),
                        true);
        UUID courseId = shared.isEmpty() ? null : shared.getFirst().id();
        String courseName = shared.isEmpty() ? null : shared.getFirst().name();
        return new ChatConversationView(
                row.conversation().id(),
                contactView(safeAccount, shared),
                courseId,
                courseName,
                lastMessage,
                row.conversation().lastMessageAt(),
                row.unreadCount());
    }

    private ChatContactView contactView(DirectoryAccount account, List<SharedCourse> shared) {
        List<SharedCourseView> courseViews = shared.stream()
                .map(course -> new SharedCourseView(course.id(), course.name()))
                .toList();
        return new ChatContactView(
                account.accountId(),
                account.username(),
                account.role(),
                courseViews,
                presence.isOnline(account.accountId()));
    }

    private ChatMessageView messageView(
            ChatMessage message, UUID me, Instant peerRead) {
        boolean outgoing = message.senderAccountId().equals(me);
        boolean read = !outgoing
                || (peerRead != null && !message.createdAt().isAfter(peerRead));
        return new ChatMessageView(
                message.id(),
                message.conversationId(),
                message.senderAccountId(),
                message.body(),
                message.createdAt(),
                read);
    }

    private static boolean isAdmin(CurrentUser me) {
        return me.type() == AccountType.ADMIN;
    }

    private static DomainException notEligible() {
        return new DomainException(
                ErrorCode.CHAT_NOT_ELIGIBLE,
                "该用户不在可聊天范围内",
                Map.of());
    }
}
