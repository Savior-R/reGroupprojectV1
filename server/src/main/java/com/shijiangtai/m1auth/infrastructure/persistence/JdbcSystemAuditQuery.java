package com.shijiangtai.m1auth.infrastructure.persistence;

import com.shijiangtai.m1auth.application.SystemAuditService;
import com.shijiangtai.m1auth.application.SystemAuditView;
import com.shijiangtai.m1auth.application.port.SystemAuditQuery;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 系统管理员只读审计查询实现（跨 schema 只读查询既有审计表）。
 *
 * <p>只执行 SELECT，不写业务表；来源：
 * {@code m1_auth.auth_login_events}、{@code m2_course.course_audit_logs}、
 * {@code m3_classroom.events}。所有查询按时间倒序并受 {@code limit} 限制。
 */
@Repository
public class JdbcSystemAuditQuery implements SystemAuditQuery {

    private static final Map<String, String> LOGIN_EVENT_LABELS = Map.of(
            "login", "登录",
            "bind", "绑定",
            "unbind", "解绑");
    private static final Map<String, String> LOGIN_METHOD_LABELS = Map.of(
            "password", "密码",
            "email", "邮箱",
            "wechat", "微信");
    private static final Map<String, String> CLASSROOM_EVENT_LABELS = Map.ofEntries(
            Map.entry("session.started", "课堂开始"),
            Map.entry("session.ended", "课堂结束"),
            Map.entry("session.failed", "会话失败"),
            Map.entry("session.time_tick", "课堂计时"),
            Map.entry("classroom.state_changed", "课堂阶段切换"),
            Map.entry("classroom.question_asked", "课堂提问"),
            Map.entry("student.hand_raised", "学生举手"),
            Map.entry("student.question", "学生提问"),
            Map.entry("teacher.intent_classified", "教师意图识别"),
            Map.entry("recording.ready_ack", "录制就绪"),
            Map.entry("perception.screen_changed", "画面变化"));

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcSystemAuditQuery(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<SystemAuditView.Entry> query(
            String category, Instant from, Instant to, String keyword, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("from", from == null
                        ? null
                        : OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
                .addValue("to", to == null
                        ? null
                        : OffsetDateTime.ofInstant(to, ZoneOffset.UTC))
                .addValue("pattern", keyword == null ? null : "%" + keyword + "%")
                .addValue("limit", limit);
        return switch (category) {
            case SystemAuditService.CATEGORY_LOGIN -> loginEntries(params);
            case SystemAuditService.CATEGORY_COURSE -> courseEntries(params);
            case SystemAuditService.CATEGORY_CLASSROOM -> classroomEntries(params);
            default -> List.of();
        };
    }

    private List<SystemAuditView.Entry> loginEntries(MapSqlParameterSource params) {
        String sql = """
                SELECT e.id, e.account_id, e.event_type, e.method, e.provider,
                       e.success, e.ip::text AS ip, e.user_agent, e.created_at,
                       COALESCE(a.username, '') AS actor
                  FROM m1_auth.auth_login_events e
                  LEFT JOIN m1_auth.accounts a ON a.id = e.account_id
                 WHERE (CAST(:from AS timestamptz) IS NULL
                        OR e.created_at >= CAST(:from AS timestamptz))
                   AND (CAST(:to AS timestamptz) IS NULL
                        OR e.created_at <= CAST(:to AS timestamptz))
                   AND (CAST(:pattern AS text) IS NULL
                        OR COALESCE(a.username, '') ILIKE CAST(:pattern AS text)
                        OR COALESCE(e.ip::text, '') ILIKE CAST(:pattern AS text)
                        OR e.method ILIKE CAST(:pattern AS text)
                        OR e.event_type ILIKE CAST(:pattern AS text)
                        OR COALESCE(e.user_agent, '') ILIKE CAST(:pattern AS text))
                 ORDER BY e.created_at DESC, e.id DESC
                 LIMIT :limit
                """;
        return jdbc.query(sql, params, (rs, rowNum) -> loginEntry(rs));
    }

    private SystemAuditView.Entry loginEntry(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        UUID accountId = rs.getObject("account_id", UUID.class);
        String actor = rs.getString("actor");
        String eventType = rs.getString("event_type");
        String method = rs.getString("method");
        String provider = rs.getString("provider");
        boolean success = rs.getBoolean("success");
        String ip = rs.getString("ip");
        String userAgent = rs.getString("user_agent");
        Instant occurredAt = instant(rs, "created_at");

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("account_id", accountId);
        detail.put("event_type", eventType);
        detail.put("method", method);
        detail.put("provider", provider);
        detail.put("success", success);
        detail.put("ip", ip);
        detail.put("user_agent", userAgent);

        String summary = LOGIN_EVENT_LABELS.getOrDefault(eventType, eventType)
                + (success ? "成功" : "失败")
                + "（" + LOGIN_METHOD_LABELS.getOrDefault(method, method) + "）";
        return new SystemAuditView.Entry(
                id,
                SystemAuditService.CATEGORY_LOGIN,
                occurredAt,
                actor == null || actor.isBlank() ? "（未定位账号）" : actor,
                eventType,
                summary,
                detail);
    }

    private List<SystemAuditView.Entry> courseEntries(MapSqlParameterSource params) {
        String sql = """
                SELECT l.id, l.course_id, c.name AS course_name, l.actor_account_id,
                       COALESCE(a.username, '') AS actor, l.action, l.summary, l.created_at
                  FROM m2_course.course_audit_logs l
                  LEFT JOIN m2_course.courses c ON c.id = l.course_id
                  LEFT JOIN m1_auth.accounts a ON a.id = l.actor_account_id
                 WHERE (CAST(:from AS timestamptz) IS NULL
                        OR l.created_at >= CAST(:from AS timestamptz))
                   AND (CAST(:to AS timestamptz) IS NULL
                        OR l.created_at <= CAST(:to AS timestamptz))
                   AND (CAST(:pattern AS text) IS NULL
                        OR COALESCE(c.name, '') ILIKE CAST(:pattern AS text)
                        OR COALESCE(a.username, '') ILIKE CAST(:pattern AS text)
                        OR l.action ILIKE CAST(:pattern AS text)
                        OR l.summary ILIKE CAST(:pattern AS text))
                 ORDER BY l.created_at DESC, l.id DESC
                 LIMIT :limit
                """;
        return jdbc.query(sql, params, (rs, rowNum) -> {
            UUID id = rs.getObject("id", UUID.class);
            UUID courseId = rs.getObject("course_id", UUID.class);
            UUID actorId = rs.getObject("actor_account_id", UUID.class);
            String courseName = rs.getString("course_name");
            String actor = rs.getString("actor");
            String action = rs.getString("action");
            String summary = rs.getString("summary");
            Instant occurredAt = instant(rs, "created_at");

            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("course_id", courseId);
            detail.put("course_name", courseName);
            detail.put("actor_account_id", actorId);
            detail.put("action", action);
            return new SystemAuditView.Entry(
                    id,
                    SystemAuditService.CATEGORY_COURSE,
                    occurredAt,
                    actor == null || actor.isBlank() ? "（未知操作人）" : actor,
                    action,
                    summary,
                    detail);
        });
    }

    private List<SystemAuditView.Entry> classroomEntries(MapSqlParameterSource params) {
        String sql = """
                SELECT e.id, e.session_id, e.seq, e.type, e.actor, e.target,
                       e.payload::text AS payload, e.created_at,
                       COALESCE(sa.username, '') AS student_username,
                       s.session_type, s.mode
                  FROM m3_classroom.events e
                  JOIN m3_classroom.sessions s ON s.id = e.session_id
                  LEFT JOIN m1_auth.accounts sa ON sa.id = s.student_account_id
                 WHERE (CAST(:from AS timestamptz) IS NULL
                        OR e.created_at >= CAST(:from AS timestamptz))
                   AND (CAST(:to AS timestamptz) IS NULL
                        OR e.created_at <= CAST(:to AS timestamptz))
                   AND (CAST(:pattern AS text) IS NULL
                        OR e.type ILIKE CAST(:pattern AS text)
                        OR COALESCE(e.actor, '') ILIKE CAST(:pattern AS text)
                        OR COALESCE(e.target, '') ILIKE CAST(:pattern AS text)
                        OR e.payload::text ILIKE CAST(:pattern AS text)
                        OR COALESCE(sa.username, '') ILIKE CAST(:pattern AS text)
                        OR e.session_id::text ILIKE CAST(:pattern AS text)
                        OR CAST(e.seq AS text) ILIKE CAST(:pattern AS text))
                 ORDER BY e.created_at DESC, e.seq DESC
                 LIMIT :limit
                """;
        return jdbc.query(sql, params, (rs, rowNum) -> {
            UUID id = rs.getObject("id", UUID.class);
            UUID sessionId = rs.getObject("session_id", UUID.class);
            long seq = rs.getLong("seq");
            String type = rs.getString("type");
            String actor = rs.getString("actor");
            String target = rs.getString("target");
            String rawPayload = rs.getString("payload");
            Instant occurredAt = instant(rs, "created_at");
            String studentUsername = rs.getString("student_username");
            String sessionType = rs.getString("session_type");
            String mode = rs.getString("mode");

            Map<String, Object> payload = parsePayload(rawPayload);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("session_id", sessionId);
            detail.put("seq", seq);
            detail.put("type", type);
            detail.put("actor", actor);
            detail.put("target", target);
            detail.put("student_username", studentUsername);
            detail.put("session_type", sessionType);
            detail.put("mode", mode);
            detail.put("payload", payload);

            String displayActor = actor;
            if (displayActor == null || displayActor.isBlank()) {
                displayActor = studentUsername == null || studentUsername.isBlank()
                        ? "（系统）"
                        : studentUsername;
            }
            return new SystemAuditView.Entry(
                    id,
                    SystemAuditService.CATEGORY_CLASSROOM,
                    occurredAt,
                    displayActor,
                    type,
                    classroomSummary(type, payload),
                    detail);
        });
    }

    private Map<String, Object> parsePayload(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(raw, new TypeReference<Map<String, Object>>() { });
        } catch (RuntimeException exception) {
            return Map.of("raw", raw);
        }
    }

    private static String classroomSummary(String type, Map<String, Object> payload) {
        String label = CLASSROOM_EVENT_LABELS.getOrDefault(type, type);
        Object reason = payload.get("reason");
        if (reason != null) {
            return label + "：" + reason;
        }
        Object from = payload.get("from");
        Object to = payload.get("to");
        if (from != null && to != null) {
            return label + "（" + from + " → " + to + "）";
        }
        return label;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
