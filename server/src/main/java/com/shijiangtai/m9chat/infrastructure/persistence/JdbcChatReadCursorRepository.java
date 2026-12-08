package com.shijiangtai.m9chat.infrastructure.persistence;

import com.shijiangtai.m9chat.application.port.ChatReadCursorRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcChatReadCursorRepository implements ChatReadCursorRepository {

    private final JdbcTemplate jdbc;

    public JdbcChatReadCursorRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Instant> findLastRead(UUID conversationId, UUID accountId) {
        return jdbc.query("""
                        SELECT last_read_at
                        FROM m9_chat.read_cursors
                        WHERE conversation_id = ? AND account_id = ?
                        """,
                (rs, rowNum) -> rs.getTimestamp("last_read_at").toInstant(),
                conversationId, accountId)
                .stream().findFirst();
    }

    @Override
    public void markRead(UUID conversationId, UUID accountId, Instant at) {
        jdbc.update("""
                INSERT INTO m9_chat.read_cursors (conversation_id, account_id, last_read_at)
                VALUES (?, ?, ?)
                ON CONFLICT (conversation_id, account_id) DO UPDATE
                SET last_read_at = GREATEST(m9_chat.read_cursors.last_read_at, EXCLUDED.last_read_at)
                """, conversationId, accountId, Timestamp.from(at));
    }

    @Override
    public void markAllRead(UUID accountId, Instant at) {
        jdbc.update("""
                INSERT INTO m9_chat.read_cursors (conversation_id, account_id, last_read_at)
                SELECT c.id, ?, ?
                FROM m9_chat.conversations c
                WHERE c.user_low = ? OR c.user_high = ?
                ON CONFLICT (conversation_id, account_id) DO UPDATE
                SET last_read_at = GREATEST(m9_chat.read_cursors.last_read_at, EXCLUDED.last_read_at)
                """, accountId, Timestamp.from(at), accountId, accountId);
    }
}
