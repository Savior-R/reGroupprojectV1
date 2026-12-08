package com.shijiangtai.m9chat.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m9chat.application.port.ChatDirectoryPort;
import com.shijiangtai.m9chat.application.port.ChatMessageRepository;
import com.shijiangtai.m9chat.application.port.ChatPresencePort;
import com.shijiangtai.m9chat.application.port.ChatReadCursorRepository;
import com.shijiangtai.m9chat.application.port.ChatRealtimePort;
import com.shijiangtai.m9chat.application.port.ChatTicketStore;
import com.shijiangtai.m9chat.application.port.ConversationRepository;
import com.shijiangtai.m9chat.application.view.ChatMessageView;
import com.shijiangtai.m9chat.application.view.ChatThreadView;
import com.shijiangtai.m9chat.domain.ChatConversation;
import com.shijiangtai.m9chat.domain.ChatMessage;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.domain.SchoolId;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChatApplicationServiceTest {

    private static final UUID SCHOOL = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID TEACHER = UUID.fromString("20000000-0000-0000-0000-000000000011");
    private static final UUID STUDENT = UUID.fromString("20000000-0000-0000-0000-000000000101");
    private static final UUID OTHER = UUID.fromString("20000000-0000-0000-0000-000000000102");
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private FakeConversations conversations;
    private FakeMessages messages;
    private FakeCursors cursors;
    private FakeDirectory directory;
    private RecordingRealtime realtime;
    private ChatApplicationService service;

    @BeforeEach
    void setUp() {
        conversations = new FakeConversations();
        messages = new FakeMessages();
        cursors = new FakeCursors();
        directory = new FakeDirectory();
        realtime = new RecordingRealtime();
        ChatWsTicketService tickets = new ChatWsTicketService(
                new FakeTicketStore(), () -> NOW);
        service = new ChatApplicationService(
                conversations,
                messages,
                cursors,
                directory,
                realtime,
                id -> true,
                tickets,
                new SequentialIds(),
                () -> NOW);
    }

    @Test
    void openConversationRejectsSelfAndIneligiblePeers() {
        CurrentUser me = user(STUDENT, AccountType.STUDENT);

        assertThatThrownBy(() -> service.openConversation(me, STUDENT))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CHAT_NOT_ELIGIBLE);

        assertThatThrownBy(() -> service.openConversation(me, OTHER))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CHAT_NOT_ELIGIBLE);
    }

    @Test
    void openConversationCreatesNormalizedPair() {
        directory.contacts.put(OTHER, contact(OTHER, "陈一凡", "student"));
        CurrentUser me = user(STUDENT, AccountType.STUDENT);

        var opened = service.openConversation(me, OTHER);

        assertThat(opened.created()).isTrue();
        assertThat(opened.conversation().peer().username()).isEqualTo("陈一凡");
        ChatConversation stored = conversations.only();
        assertThat(stored.userLow()).isEqualTo(STUDENT);
        assertThat(stored.userHigh()).isEqualTo(OTHER);

        var again = service.openConversation(me, OTHER);
        assertThat(again.created()).isFalse();
        assertThat(conversations.size()).isEqualTo(1);
    }

    @Test
    void sendMessageTrimsBodyAndPushesUnreadToPeer() {
        ChatConversation conversation = conversation();
        conversations.save(conversation);
        CurrentUser me = user(STUDENT, AccountType.STUDENT);

        ChatMessageView sent = service.sendMessage(me, conversation.id(), "  你好  ", "client-1");

        assertThat(sent.body()).isEqualTo("你好");
        assertThat(messages.saved).hasSize(1);
        assertThat(realtime.lastMessageTo).containsEntry(TEACHER, 1);
        assertThat(cursors.lastRead(conversation.id(), STUDENT)).isEqualTo(NOW);
    }

    @Test
    void duplicateClientMessageIdDoesNotInsertTwice() {
        ChatConversation conversation = conversation();
        conversations.save(conversation);
        ChatMessage existing = new ChatMessage(
                UUID.randomUUID(), conversation.id(), STUDENT, "client-1", "第一次", NOW);
        messages.insert(existing);
        CurrentUser me = user(STUDENT, AccountType.STUDENT);

        ChatMessageView sent = service.sendMessage(me, conversation.id(), "第二次", "client-1");

        assertThat(sent.id()).isEqualTo(existing.id());
        assertThat(sent.body()).isEqualTo("第一次");
        assertThat(messages.saved).hasSize(1);
    }

    @Test
    void listMessagesMarksReadAgainstPeerCursor() {
        ChatConversation conversation = conversation();
        conversations.save(conversation);
        ChatMessage own = new ChatMessage(
                UUID.randomUUID(), conversation.id(), STUDENT, "c1", "我的消息", NOW.minusSeconds(60));
        ChatMessage incoming = new ChatMessage(
                UUID.randomUUID(), conversation.id(), TEACHER, "c2", "老师消息", NOW.minusSeconds(30));
        messages.insert(own);
        messages.insert(incoming);
        cursors.markRead(conversation.id(), TEACHER, NOW);
        CurrentUser me = user(STUDENT, AccountType.STUDENT);

        ChatThreadView thread = service.listMessages(me, conversation.id(), null, 50);

        assertThat(thread.items()).hasSize(2);
        assertThat(thread.items().get(0).read()).isTrue();
        assertThat(thread.items().get(1).read()).isTrue();
    }

    @Test
    void nonParticipantCannotReadOrSend() {
        ChatConversation conversation = conversation();
        conversations.save(conversation);
        CurrentUser outsider = user(OTHER, AccountType.STUDENT);

        assertThatThrownBy(() -> service.listMessages(outsider, conversation.id(), null, 50))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CHAT_CONVERSATION_NOT_FOUND);
        assertThatThrownBy(() -> service.sendMessage(outsider, conversation.id(), "hi", "c"))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CHAT_CONVERSATION_NOT_FOUND);
    }

    private static ChatConversation conversation() {
        return ChatConversation.create(
                UUID.randomUUID(), SCHOOL, TEACHER, STUDENT, NOW.minusSeconds(3600));
    }

    private static CurrentUser user(UUID accountId, AccountType type) {
        return new CurrentUser(new AccountId(accountId), new SchoolId(SCHOOL), type);
    }

    private static ChatDirectoryPort.Contact contact(UUID id, String name, String role) {
        return new ChatDirectoryPort.Contact(
                new ChatDirectoryPort.DirectoryAccount(id, name, role, SCHOOL),
                List.of(new ChatDirectoryPort.SharedCourse(
                        UUID.fromString("40000000-0000-0000-0000-000000000101"), "语文教学论")));
    }

    private static final class SequentialIds implements IdGenerator {
        private final AtomicInteger counter = new AtomicInteger();

        @Override
        public UUID nextId() {
            return UUID.fromString(String.format(
                    "00000000-0000-0000-0000-%012d", counter.incrementAndGet()));
        }
    }

    private static final class FakeConversations implements ConversationRepository {
        private final Map<UUID, ChatConversation> rows = new LinkedHashMap<>();

        void save(ChatConversation conversation) {
            rows.put(conversation.id(), conversation);
        }

        ChatConversation only() {
            return rows.values().iterator().next();
        }

        int size() {
            return rows.size();
        }

        @Override
        public Optional<ChatConversation> findById(UUID id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<ChatConversation> findByPair(UUID schoolId, UUID userLow, UUID userHigh) {
            return rows.values().stream()
                    .filter(row -> row.schoolId().equals(schoolId)
                            && row.userLow().equals(userLow)
                            && row.userHigh().equals(userHigh))
                    .findFirst();
        }

        @Override
        public ChatConversation createIfAbsent(ChatConversation conversation) {
            return rows.computeIfAbsent(conversation.id(), key -> conversation);
        }

        @Override
        public List<ConversationListRow> listForAccount(UUID accountId) {
            return List.of();
        }

        @Override
        public void touchLastMessage(UUID conversationId, Instant at) {
            ChatConversation current = rows.get(conversationId);
            rows.put(conversationId, new ChatConversation(
                    current.id(), current.schoolId(), current.userLow(), current.userHigh(),
                    current.createdAt(), at));
        }
    }

    private static final class FakeMessages implements ChatMessageRepository {
        private final List<ChatMessage> saved = new ArrayList<>();

        @Override
        public Optional<ChatMessage> findByClientId(
                UUID conversationId, UUID senderAccountId, String clientId) {
            return saved.stream()
                    .filter(message -> message.conversationId().equals(conversationId)
                            && message.senderAccountId().equals(senderAccountId)
                            && message.clientMessageId().equals(clientId))
                    .findFirst();
        }

        @Override
        public ChatMessage insert(ChatMessage message) {
            saved.add(message);
            return message;
        }

        @Override
        public List<ChatMessage> findPage(UUID conversationId, Instant before, int limitPlusOne) {
            return saved.stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .toList();
        }

        @Override
        public int countUnread(UUID conversationId, UUID accountId) {
            return (int) saved.stream()
                    .filter(message -> message.conversationId().equals(conversationId))
                    .filter(message -> !message.senderAccountId().equals(accountId))
                    .count();
        }

        @Override
        public int countUnreadTotal(UUID accountId) {
            return (int) saved.stream()
                    .filter(message -> !message.senderAccountId().equals(accountId))
                    .count();
        }
    }

    private static final class FakeCursors implements ChatReadCursorRepository {
        private final Map<String, Instant> rows = new HashMap<>();

        Instant lastRead(UUID conversationId, UUID accountId) {
            return rows.get(conversationId + ":" + accountId);
        }

        @Override
        public Optional<Instant> findLastRead(UUID conversationId, UUID accountId) {
            return Optional.ofNullable(lastRead(conversationId, accountId));
        }

        @Override
        public void markRead(UUID conversationId, UUID accountId, Instant at) {
            rows.put(conversationId + ":" + accountId, at);
        }

        @Override
        public void markAllRead(UUID accountId, Instant at) {
        }
    }

    private static final class FakeDirectory implements ChatDirectoryPort {
        private final Map<UUID, Contact> contacts = new HashMap<>();

        @Override
        public List<Contact> findEligibleContacts(
                UUID accountId, UUID schoolId, boolean admin, String query, int limit) {
            return List.copyOf(contacts.values());
        }

        @Override
        public Optional<Contact> findEligibleContact(
                UUID accountId, UUID schoolId, boolean admin, UUID peerAccountId) {
            return Optional.ofNullable(contacts.get(peerAccountId));
        }

        @Override
        public Map<UUID, DirectoryAccount> findAccounts(Collection<UUID> accountIds) {
            Map<UUID, DirectoryAccount> result = new HashMap<>();
            for (UUID id : accountIds) {
                Contact contact = contacts.get(id);
                if (contact != null) {
                    result.put(id, contact.account());
                }
            }
            return result;
        }

        @Override
        public Map<UUID, List<SharedCourse>> sharedCourses(UUID accountId, Collection<UUID> peerIds) {
            Map<UUID, List<SharedCourse>> result = new HashMap<>();
            for (UUID id : peerIds) {
                Contact contact = contacts.get(id);
                if (contact != null) {
                    result.put(id, contact.sharedCourses());
                }
            }
            return result;
        }
    }

    private static final class RecordingRealtime implements ChatRealtimePort {
        private final Map<UUID, Integer> lastMessageTo = new HashMap<>();

        @Override
        public void messageCreated(
                ChatConversation conversation,
                ChatMessageView message,
                Map<UUID, Integer> unreadByAccount) {
            lastMessageTo.putAll(unreadByAccount);
        }

        @Override
        public void conversationRead(UUID conversationId, UUID readerAccountId, UUID peerAccountId) {
        }
    }

    private static final class FakeTicketStore implements ChatTicketStore {
        private final Map<String, UUID> tickets = new HashMap<>();

        @Override
        public String issue(UUID accountId, Duration ttl) {
            String ticket = UUID.randomUUID().toString();
            tickets.put(ticket, accountId);
            return ticket;
        }

        @Override
        public Optional<UUID> consume(String ticket) {
            return Optional.ofNullable(tickets.remove(ticket));
        }
    }
}
