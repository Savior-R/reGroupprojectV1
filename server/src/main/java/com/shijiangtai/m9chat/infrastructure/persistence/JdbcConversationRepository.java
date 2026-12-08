package com.shijiangtai.m9chat.infrastructure.persistence;

import com.shijiangtai.m9chat.application.port.ConversationRepository;
import com.shijiangtai.m9chat.domain.ChatConversation;
import com.shijiangtai.m9chat.domain.ChatMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcConversationRepository implements ConversationRepository {

    private final JdbcTemplate jdbc;

    public JdbcConversationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ChatConversation> findById(UUID id) {
        return jdbc.query("""
                        SELECT id, school_id, user_low, user_high, created_at, last_message_at
                        FROM m9_chat.conversations
                        WHERE id = ?
                        """,
                (rs, rowNum) -> conversation(rs), id)
                .stream().findFirst();
    }

    @Override
    public Optional<ChatConversation> findByPair(UUID schoolId, UUID userLow, UUID userHigh) {
        return jdbc.query("""
                        SELECT id, school_id, user_low, user_high, created_at, last_message_at
                        FROM m9_chat.conversations
                        WHERE school_id = ? AND user_low = ? AND user_high = ?
                        """,
                (rs, rowNum) -> conversation(rs), schoolId, userLow, userHigh)
                .stream().findFirst();
    }

    @Override
    public ChatConversation createIfAbsent(ChatConversation conversation) {
        jdbc.update("""
                        INSERT INTO m9_chat.conversations
                            (id, school_id, user_low, user_high, created_at, last_message_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (school_id, user_low, user_high) DO NOTHING
                        """,
                conversation.id(),
                conversation.schoolId(),
                conversation.userLow(),
                conversation.userHigh(),
                Timestamp.from(conversation.createdAt()),
                Timestamp.from(conversation.lastMessageAt()));
        return findByPair(
                conversation.schoolId(), conversation.userLow(), conversation.userHigh())
                .orElseThrow(() -> new IllegalStateException("conversation insert did not persist"));
    }

    @Override
    public List<ConversationListRow> listForAccount(UUID accountId) {
        return jdbc.query("""
                        SELECT c.id, c.school_id, c.user_low, c.user_high,
                               c.created_at, c.last_message_at,
                               lm.id AS last_id, lm.sender_account_id AS last_sender,
                               lm.body AS last_body, lm.created_at AS last_created,
                               COALESCE(u.unread_count, 0) AS unread_count
                        FROM m9_chat.conversations c
                        LEFT JOIN LATERAL (
                            SELECT m.id, m.sender_account_id, m.body, m.created_at
                            FROM m9_chat.messages m
                            WHERE m.conversation_id = c.id
                            ORDER BY m.created_at DESC, m.id DESC
                            LIMIT 1
                        ) lm ON true
                        LEFT JOIN (
                            SELECT m.conversation_id, count(*) AS unread_count
                            FROM m9_chat.messages m
                            LEFT JOIN m9_chat.read_cursors r
                              ON r.conversation_id = m.conversation_id AND r.account_id = ?
                            WHERE m.sender_account_id <> ?
                              AND (r.last_read_at IS NULL OR m.created_at > r.last_read_at)
                            GROUP BY m.conversation_id
                        ) u ON u.conversation_id = c.id
                        WHERE c.user_low = ? OR c.user_high = ?
                        ORDER BY c.last_message_at DESC
                        LIMIT 200
                        """,
                (rs, rowNum) -> {
                    ChatConversation conversation = conversation(rs);
                    ChatMessage last = null;
                    UUID lastId = rs.getObject("last_id", UUID.class);
                    if (lastId != null) {
                        last = new ChatMessage(
                                lastId,
                                conversation.id(),
                                rs.getObject("last_sender", UUID.class),
                                "history",
                                rs.getString("last_body"),
                                instant(rs.getTimestamp("last_created")));
                    }
                    return new ConversationListRow(
                            conversation, last, rs.getInt("unread_count"));
                },
                accountId, accountId, accountId, accountId);
    }

    @Override
    public void touchLastMessage(UUID conversationId, Instant at) {
        jdbc.update("""
                UPDATE m9_chat.conversations
                SET last_message_at = GREATEST(last_message_at, ?)
                WHERE id = ?
                """, Timestamp.from(at), conversationId);
    }

    private static ChatConversation conversation(ResultSet rs) throws SQLException {
        return new ChatConversation(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("user_low", UUID.class),
                rs.getObject("user_high", UUID.class),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("last_message_at")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
