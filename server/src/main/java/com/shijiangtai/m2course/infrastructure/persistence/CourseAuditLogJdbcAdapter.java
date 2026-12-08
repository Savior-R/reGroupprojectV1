package com.shijiangtai.m2course.infrastructure.persistence;

import com.shijiangtai.m2course.application.port.CourseAuditLogRepository;
import com.shijiangtai.m2course.application.view.CourseAuditLogView;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CourseAuditLogJdbcAdapter implements CourseAuditLogRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public CourseAuditLogJdbcAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(
            CourseId courseId,
            AccountId actorId,
            String action,
            String summary,
            Instant now) {
        jdbc.update("""
                INSERT INTO m2_course.course_audit_logs
                    (course_id, actor_account_id, action, summary, created_at)
                VALUES (:courseId, :actorId, :action, :summary, :createdAt)
                """, new MapSqlParameterSource()
                .addValue("courseId", courseId.value())
                .addValue("actorId", actorId.value())
                .addValue("action", action)
                .addValue("summary", summary)
                .addValue("createdAt", java.sql.Timestamp.from(now)));
    }

    @Override
    public List<CourseAuditLogView> findRecent(CourseId courseId, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 50);
        return jdbc.query("""
                SELECT l.id, l.action, l.summary, l.actor_account_id,
                       COALESCE(a.username, '') AS actor_username, l.created_at
                  FROM m2_course.course_audit_logs l
                  LEFT JOIN m1_auth.accounts a ON a.id = l.actor_account_id
                 WHERE l.course_id = :courseId
                 ORDER BY l.created_at DESC, l.id DESC
                 LIMIT :limit
                """, new MapSqlParameterSource()
                .addValue("courseId", courseId.value())
                .addValue("limit", safeLimit),
                (rs, rowNum) -> new CourseAuditLogView(
                        rs.getObject("id", UUID.class),
                        rs.getString("action"),
                        rs.getString("summary"),
                        rs.getObject("actor_account_id", UUID.class),
                        rs.getString("actor_username"),
                        rs.getTimestamp("created_at").toInstant()));
    }
}
