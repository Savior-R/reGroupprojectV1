package com.shijiangtai.m9chat.infrastructure.persistence;

import com.shijiangtai.m9chat.application.port.ChatMessageRepository;
import com.shijiangtai.m9chat.domain.ChatMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcChatMessageRepository implements ChatMessageRepository {

    private final JdbcTemplate jdbc;

    public JdbcChatMessageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ChatMessage> findByClientId(
            UUID conversationId, UUID senderAccountId, String clientId) {
        return jdbc.query("""
                        SELECT id, conversation_id, sender_account_id, client_message_id,
                               body, created_at
                        FROM m9_chat.messages
                        WHERE conversation_id = ? AND sender_account_id = ?
                          AND client_message_id = ?
                        """,
                (rs, rowNum) -> message(rs),
                conversationId, senderAccountId, clientId)
                .stream().findFirst();
    }

    @Override
    public ChatMessage insert(ChatMessage message) {
        try {
            jdbc.update("""
                            INSERT INTO m9_chat.messages
                                (id, conversation_id, sender_account_id, client_message_id,
                                 body, created_at)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """,
                    message.id(),
                    message.conversationId(),
                    message.senderAccountId(),
                    message.clientMessageId(),
                    message.body(),
                    Timestamp.from(message.createdAt()));
            return message;
        } catch (DuplicateKeyException exception) {
            return findByClientId(
                    message.conversationId(),
                    message.senderAccountId(),
                    message.clientMessageId())
                    .orElseThrow(() -> exception);
        }
    }

    @Override
    public List<ChatMessage> findPage(UUID conversationId, Instant before, int limitPlusOne) {
        List<ChatMessage> rows = new ArrayList<>();
        if (before == null) {
            rows.addAll(jdbc.query("""
                            SELECT id, conversation_id, sender_account_id, client_message_id,
                                   body, created_at
                            FROM m9_chat.messages
                            WHERE conversation_id = ?
                            ORDER BY created_at DESC, id DESC
                            LIMIT ?
                            """,
                    (rs, rowNum) -> message(rs), conversationId, limitPlusOne));
        } else {
            rows.addAll(jdbc.query("""
                            SELECT id, conversation_id, sender_account_id, client_message_id,
                                   body, created_at
                            FROM m9_chat.messages
                            WHERE conversation_id = ? AND created_at < ?
                            ORDER BY created_at DESC, id DESC
                            LIMIT ?
                            """,
                    (rs, rowNum) -> message(rs),
                    conversationId, Timestamp.from(before), limitPlusOne));
        }
        Collections.reverse(rows);
        return rows;
    }

    @Override
    public int countUnread(UUID conversationId, UUID accountId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*)
                FROM m9_chat.messages m
                LEFT JOIN m9_chat.read_cursors r
                  ON r.conversation_id = m.conversation_id AND r.account_id = ?
                WHERE m.conversation_id = ?
                  AND m.sender_account_id <> ?
                  AND (r.last_read_at IS NULL OR m.created_at > r.last_read_at)
                """, Integer.class, accountId, conversationId, accountId);
        return count == null ? 0 : count;
    }

    @Override
    public int countUnreadTotal(UUID accountId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*)
                FROM m9_chat.messages m
                JOIN m9_chat.conversations c ON c.id = m.conversation_id
                LEFT JOIN m9_chat.read_cursors r
                  ON r.conversation_id = m.conversation_id AND r.account_id = ?
                WHERE (c.user_low = ? OR c.user_high = ?)
                  AND m.sender_account_id <> ?
                  AND (r.last_read_at IS NULL OR m.created_at > r.last_read_at)
                """, Integer.class, accountId, accountId, accountId, accountId);
        return count == null ? 0 : count;
    }

    private static ChatMessage message(ResultSet rs) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        return new ChatMessage(
                rs.getObject("id", UUID.class),
                rs.getObject("conversation_id", UUID.class),
                rs.getObject("sender_account_id", UUID.class),
                rs.getString("client_message_id"),
                rs.getString("body"),
                created.toInstant());
    }
}
