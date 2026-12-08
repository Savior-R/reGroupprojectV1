package com.shijiangtai.m9chat.infrastructure.persistence;

import com.shijiangtai.m9chat.application.port.NotificationRepository;
import com.shijiangtai.m9chat.domain.ChatNotification;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcNotificationRepository implements NotificationRepository {

    private final JdbcTemplate jdbc;

    public JdbcNotificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ChatNotification> listForAccount(UUID accountId, int limit) {
        return jdbc.query("""
                        SELECT id, school_id, recipient_account_id, type, title, body,
                               link, read_at, created_at
                        FROM m9_chat.notifications
                        WHERE recipient_account_id = ?
                        ORDER BY created_at DESC
                        LIMIT ?
                        """,
                (rs, rowNum) -> notification(rs), accountId, limit);
    }

    @Override
    public int countUnread(UUID accountId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*)
                FROM m9_chat.notifications
                WHERE recipient_account_id = ? AND read_at IS NULL
                """, Integer.class, accountId);
        return count == null ? 0 : count;
    }

    @Override
    public int markAllRead(UUID accountId, Instant at) {
        return jdbc.update("""
                UPDATE m9_chat.notifications
                SET read_at = ?
                WHERE recipient_account_id = ? AND read_at IS NULL
                """, Timestamp.from(at), accountId);
    }

    @Override
    public boolean markRead(UUID notificationId, UUID accountId, Instant at) {
        return jdbc.update("""
                UPDATE m9_chat.notifications
                SET read_at = ?
                WHERE id = ? AND recipient_account_id = ? AND read_at IS NULL
                """, Timestamp.from(at), notificationId, accountId) > 0;
    }

    @Override
    public void save(ChatNotification notification) {
        jdbc.update("""
                        INSERT INTO m9_chat.notifications
                            (id, school_id, recipient_account_id, type, title, body,
                             link, read_at, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (id) DO NOTHING
                        """,
                notification.id(),
                notification.schoolId(),
                notification.recipientAccountId(),
                notification.type(),
                notification.title(),
                notification.body(),
                notification.link(),
                notification.readAt() == null ? null : Timestamp.from(notification.readAt()),
                Timestamp.from(notification.createdAt()));
    }

    private static ChatNotification notification(ResultSet rs) throws SQLException {
        Timestamp readAt = rs.getTimestamp("read_at");
        return new ChatNotification(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("recipient_account_id", UUID.class),
                rs.getString("type"),
                rs.getString("title"),
                rs.getString("body"),
                rs.getString("link"),
                readAt == null ? null : readAt.toInstant(),
                rs.getTimestamp("created_at").toInstant());
    }
}
