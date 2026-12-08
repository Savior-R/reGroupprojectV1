package com.shijiangtai.m10search.infrastructure.persistence;

import com.shijiangtai.m10search.application.SearchDocumentBatch;
import com.shijiangtai.m10search.application.SearchDocumentRepository;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Read-only source-table queries used to assemble ES documents (18 §5.2).
 *
 * <p>Every selected column is on the allow-list from M10 §3. Answer points,
 * reference material bodies, transcripts and full student answers are never
 * read here. The same SQL feeds the CDC indexer and full rebuilds.
 */
@Component
public class JdbcSearchDocumentRepository implements SearchDocumentRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcSearchDocumentRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<SearchDocument> find(SearchType type, UUID id) {
        return switch (type) {
            case COURSE -> first(jdbc.query(COURSE_SQL, (rs, row) -> course(rs), id));
            case TASK -> first(jdbc.query(TASK_SQL, (rs, row) -> task(rs), id));
            case REPORT -> first(jdbc.query(REPORT_SQL, (rs, row) -> report(rs), id))
                    .filter(document -> !document.deleted());
            case QUESTION -> first(jdbc.query(QUESTION_SQL, (rs, row) -> question(rs), id));
            case TEMPLATE -> first(jdbc.query(TEMPLATE_SQL, (rs, row) -> template(rs), id));
        };
    }

    @Override
    public List<UUID> findIds(SearchType type, UUID after, int limit) {
        return switch (type) {
            case COURSE -> pageIds("SELECT id FROM m2_course.courses", false, after, limit);
            case TASK -> pageIds(
                    "SELECT id FROM m3_classroom.tasks "
                            + "WHERE deleted_at IS NULL AND status <> 'deleted'",
                    true, after, limit);
            case QUESTION -> pageIds(
                    "SELECT id FROM m5_question.questions WHERE status = 'active'",
                    true, after, limit);
            case TEMPLATE -> pageIds(
                    "SELECT id FROM m6_training.training_templates WHERE status = 'active'",
                    true, after, limit);
            case REPORT -> pageIds("SELECT id FROM m4_eval.evaluations", false, after, limit);
        };
    }

    @Override
    public SearchDocumentBatch findBatch(SearchType type, UUID after, int limit) {
        if (type != SearchType.COURSE) {
            return SearchDocumentRepository.super.findBatch(type, after, limit);
        }
        List<CourseRow> rows = after == null
                ? jdbc.query(COURSE_FIRST_PAGE_SQL, (rs, row) -> courseRow(rs), limit)
                : jdbc.query(COURSE_PAGE_SQL, (rs, row) -> courseRow(rs), after, limit);
        if (rows.isEmpty()) {
            return new SearchDocumentBatch(List.of(), List.of());
        }
        CourseRelations relations =
                loadCourseRelations(rows.stream().map(CourseRow::id).toList());
        List<SearchDocument> documents = rows.stream()
                .map(row -> course(row, relations))
                .toList();
        return new SearchDocumentBatch(
                documents.stream().map(SearchDocument::id).toList(),
                documents);
    }

    @Override
    public List<UUID> findTaskIdsByCourse(UUID courseId) {
        return jdbc.query("""
                SELECT id
                FROM m3_classroom.tasks
                WHERE course_id = ?
                  AND deleted_at IS NULL
                  AND status <> 'deleted'
                ORDER BY id
                """, (rs, row) -> rs.getObject("id", UUID.class), courseId);
    }

    @Override
    public List<UUID> findQuestionIdsByCategory(UUID categoryId) {
        return jdbc.query("""
                SELECT id
                FROM m5_question.questions
                WHERE category_id = ? AND status = 'active'
                ORDER BY id
                """, (rs, row) -> rs.getObject("id", UUID.class), categoryId);
    }

    @Override
    public Optional<UUID> findEvaluationIdByTrainingRecordId(UUID trainingRecordId) {
        return first(jdbc.query(
                "SELECT id FROM m4_eval.evaluations WHERE training_record_id = ? LIMIT 1",
                (rs, row) -> rs.getObject("id", UUID.class),
                trainingRecordId));
    }

    // ------------------------------------------------------------------ course

    private static final String COURSE_SELECT = """
            SELECT c.id,
                   c.school_id,
                   c.name,
                   c.code,
                   c.description,
                   c.status,
                   c.updated_at,
                   COALESCE((
                       SELECT array_to_json(array_agg(DISTINCT ct.account_id))
                       FROM m2_course.course_teachers ct
                       WHERE ct.course_id = c.id AND ct.status = 'active'
                   ), '[]'::json)::text AS teacher_ids,
                   COALESCE((
                       SELECT array_to_json(array_agg(DISTINCT a.username))
                       FROM m2_course.course_teachers ct
                       JOIN m1_auth.accounts a ON a.id = ct.account_id
                       WHERE ct.course_id = c.id AND ct.status = 'active'
                   ), '[]'::json)::text AS teacher_names,
                   COALESCE((
                       SELECT array_to_json(array_agg(DISTINCT m.name))
                       FROM m2_course.course_majors cm
                       JOIN m1_auth.majors m ON m.id = cm.major_id
                       WHERE cm.course_id = c.id
                   ), '[]'::json)::text AS major_names
            FROM m2_course.courses c
            """;

    private static final String COURSE_SQL = COURSE_SELECT + " WHERE c.id = ?\n";

    /**
     * Rebuild pages read course columns only. Teacher / major rows are loaded
     * once per page by {@link #loadCourseRelations(List)}: the previous three
     * correlated subqueries per row cost ~0.7ms per course on the 10M demo
     * table, while the base page itself reads in ~1ms.
     */
    private static final String COURSE_PAGE_SELECT = """
            SELECT c.id,
                   c.school_id,
                   c.name,
                   c.code,
                   c.description,
                   c.status,
                   c.updated_at
            FROM m2_course.courses c
            """;

    private static final String COURSE_PAGE_SQL =
            COURSE_PAGE_SELECT + " WHERE c.id > ? ORDER BY c.id LIMIT ?\n";

    private static final String COURSE_FIRST_PAGE_SQL =
            COURSE_PAGE_SELECT + " ORDER BY c.id LIMIT ?\n";

    private static final String COURSE_TEACHER_BATCH_SQL = """
            SELECT ct.course_id,
                   COALESCE(array_to_json(array_agg(DISTINCT ct.account_id)),
                            '[]'::json)::text AS teacher_ids,
                   COALESCE(array_to_json(array_agg(DISTINCT a.username)
                                          FILTER (WHERE a.id IS NOT NULL)),
                            '[]'::json)::text AS teacher_names
            FROM m2_course.course_teachers ct
            LEFT JOIN m1_auth.accounts a ON a.id = ct.account_id
            WHERE ct.course_id = ANY(string_to_array(?, ',')::uuid[])
              AND ct.status = 'active'
            GROUP BY ct.course_id
            """;

    private static final String COURSE_MAJOR_BATCH_SQL = """
            SELECT cm.course_id,
                   COALESCE(array_to_json(array_agg(DISTINCT m.name)),
                            '[]'::json)::text AS major_names
            FROM m2_course.course_majors cm
            JOIN m1_auth.majors m ON m.id = cm.major_id
            WHERE cm.course_id = ANY(string_to_array(?, ',')::uuid[])
            GROUP BY cm.course_id
            """;

    private record CourseRow(
            UUID id,
            UUID schoolId,
            String name,
            String code,
            String description,
            String status,
            Instant updatedAt) {
    }

    private record CourseRelations(
            Map<UUID, List<UUID>> teacherIds,
            Map<UUID, List<String>> teacherNames,
            Map<UUID, List<String>> majorNames) {
    }

    private SearchDocument course(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String code = rs.getString("code");
        String description = rs.getString("description");
        List<UUID> teacherIds = uuidList(rs.getString("teacher_ids"));
        List<String> teacherNames = stringList(rs.getString("teacher_names"));
        List<String> majorNames = stringList(rs.getString("major_names"));

        String summary = joinNonBlank(" · ", code, description);
        if (summary.isBlank()) {
            summary = "课程";
        }
        return new SearchDocument(
                id,
                SearchType.COURSE.code(),
                rs.getObject("school_id", UUID.class),
                rs.getString("name"),
                summary,
                joinNonBlank(" ", teacherNames, majorNames),
                rs.getString("status"),
                false,
                instant(rs, "updated_at"),
                null,
                null,
                teacherIds,
                teacherNames,
                List.of(),
                null,
                null,
                meta(
                        "code", code,
                        "teacher_names", teacherNames,
                        "major_names", majorNames));
    }

    private CourseRow courseRow(ResultSet rs) throws SQLException {
        return new CourseRow(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getString("name"),
                rs.getString("code"),
                rs.getString("description"),
                rs.getString("status"),
                instant(rs, "updated_at"));
    }

    private CourseRelations loadCourseRelations(List<UUID> courseIds) {
        Map<UUID, List<UUID>> teacherIds = new HashMap<>();
        Map<UUID, List<String>> teacherNames = new HashMap<>();
        Map<UUID, List<String>> majorNames = new HashMap<>();
        String ids = String.join(",", courseIds.stream().map(UUID::toString).toList());
        jdbc.query(COURSE_TEACHER_BATCH_SQL,
                ps -> ps.setString(1, ids),
                rs -> {
                    UUID courseId = rs.getObject("course_id", UUID.class);
                    teacherIds.put(courseId, uuidList(rs.getString("teacher_ids")));
                    teacherNames.put(courseId, stringList(rs.getString("teacher_names")));
                });
        jdbc.query(COURSE_MAJOR_BATCH_SQL,
                ps -> ps.setString(1, ids),
                rs -> {
                    majorNames.put(
                            rs.getObject("course_id", UUID.class),
                            stringList(rs.getString("major_names")));
                });
        return new CourseRelations(teacherIds, teacherNames, majorNames);
    }

    private SearchDocument course(CourseRow row, CourseRelations relations) {
        List<UUID> teacherIds = relations.teacherIds().getOrDefault(row.id(), List.of());
        List<String> teacherNames = relations.teacherNames().getOrDefault(row.id(), List.of());
        List<String> majorNames = relations.majorNames().getOrDefault(row.id(), List.of());

        String summary = joinNonBlank(" · ", row.code(), row.description());
        if (summary.isBlank()) {
            summary = "课程";
        }
        return new SearchDocument(
                row.id(),
                SearchType.COURSE.code(),
                row.schoolId(),
                row.name(),
                summary,
                joinNonBlank(" ", teacherNames, majorNames),
                row.status(),
                false,
                row.updatedAt(),
                null,
                null,
                teacherIds,
                teacherNames,
                List.of(),
                null,
                null,
                meta(
                        "code", row.code(),
                        "teacher_names", teacherNames,
                        "major_names", majorNames));
    }

    // -------------------------------------------------------------------- task

    private static final String TASK_SQL = """
            SELECT t.id,
                   t.topic,
                   t.mode,
                   t.status,
                   t.updated_at,
                   t.course_id,
                   c.school_id,
                   c.name AS course_name,
                   COALESCE((
                       SELECT array_to_json(array_agg(DISTINCT ct.account_id))
                       FROM m2_course.course_teachers ct
                       WHERE ct.course_id = t.course_id AND ct.status = 'active'
                   ), '[]'::json)::text AS teacher_ids,
                   COALESCE((
                       SELECT array_to_json(array_agg(DISTINCT ta.student_account_id))
                       FROM m3_classroom.task_assignments ta
                       WHERE ta.task_id = t.id
                   ), '[]'::json)::text AS assignee_ids
            FROM m3_classroom.tasks t
            JOIN m2_course.courses c ON c.id = t.course_id
            WHERE t.id = ?
              AND t.deleted_at IS NULL
              AND t.status <> 'deleted'
              AND c.status = 'active'
            """;

    private SearchDocument task(ResultSet rs) throws SQLException {
        String courseName = rs.getString("course_name");
        String mode = rs.getString("mode");
        String status = rs.getString("status");
        return new SearchDocument(
                rs.getObject("id", UUID.class),
                SearchType.TASK.code(),
                rs.getObject("school_id", UUID.class),
                rs.getString("topic"),
                joinNonBlank(" · ", courseName, modeLabel(mode), statusLabel(status)),
                "",
                status,
                false,
                instant(rs, "updated_at"),
                rs.getObject("course_id", UUID.class),
                courseName,
                uuidList(rs.getString("teacher_ids")),
                List.of(),
                uuidList(rs.getString("assignee_ids")),
                null,
                null,
                meta(
                        "mode", mode,
                        "course_name", courseName,
                        "status", status));
    }

    // ------------------------------------------------------------------ report

    private static final String REPORT_SQL = """
            SELECT e.id,
                   e.student_account_id,
                   e.status,
                   e.total_score,
                   e.updated_at,
                   e.course_id,
                   a.school_id,
                   c.name AS course_name,
                   COALESCE(t.topic, tt.name, 'AI 评测报告') AS title,
                   COALESCE((
                       SELECT string_agg(
                                  concat_ws(' ', i.evidence, i.suggestion),
                                  ' ' ORDER BY i.sort_order)
                       FROM m4_eval.issues i
                       WHERE i.evaluation_id = e.id
                   ), '') AS body_text,
                   tr.deleted_at AS training_record_deleted_at
            FROM m4_eval.evaluations e
            JOIN m1_auth.accounts a ON a.id = e.student_account_id
            LEFT JOIN m2_course.courses c ON c.id = e.course_id
            LEFT JOIN m3_classroom.tasks t ON t.id = e.task_id
            LEFT JOIN m6_training.training_records tr ON tr.id = e.training_record_id
            LEFT JOIN m6_training.training_templates tt ON tt.id = tr.template_id
            WHERE e.id = ?
            """;

    private SearchDocument report(ResultSet rs) throws SQLException {
        boolean recordDeleted = rs.getTimestamp("training_record_deleted_at") != null;
        String courseName = rs.getString("course_name");
        String status = rs.getString("status");
        java.math.BigDecimal score = rs.getBigDecimal("total_score");
        String scoreText = score == null ? null : "得分 " + score.stripTrailingZeros().toPlainString();
        return new SearchDocument(
                rs.getObject("id", UUID.class),
                SearchType.REPORT.code(),
                rs.getObject("school_id", UUID.class),
                rs.getString("title"),
                joinNonBlank(" · ", courseName, scoreText, statusLabel(status)),
                rs.getString("body_text"),
                status,
                recordDeleted,
                instant(rs, "updated_at"),
                rs.getObject("course_id", UUID.class),
                courseName,
                List.of(),
                List.of(),
                List.of(),
                rs.getObject("student_account_id", UUID.class),
                null,
                meta(
                        "final_score", score,
                        "course_name", courseName,
                        "status", status));
    }

    // ---------------------------------------------------------------- question

    private static final String QUESTION_SQL = """
            SELECT q.id,
                   q.school_id,
                   q.stem,
                   q.status,
                   q.updated_at,
                   cat.name AS category_name
            FROM m5_question.questions q
            JOIN m5_question.categories cat ON cat.id = q.category_id
            WHERE q.id = ? AND q.status = 'active' AND cat.status = 'active'
            """;

    private SearchDocument question(ResultSet rs) throws SQLException {
        String categoryName = rs.getString("category_name");
        return new SearchDocument(
                rs.getObject("id", UUID.class),
                SearchType.QUESTION.code(),
                rs.getObject("school_id", UUID.class),
                rs.getString("stem"),
                categoryName,
                "",
                rs.getString("status"),
                false,
                instant(rs, "updated_at"),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                meta("category_name", categoryName));
    }

    // ---------------------------------------------------------------- template

    private static final String TEMPLATE_SQL = """
            SELECT t.id,
                   t.school_id,
                   t.name,
                   t.owner_account_id,
                   t.owner_role,
                   t.status,
                   t.training_level,
                   t.updated_at,
                   t.config_snapshot ->> 'topic' AS topic
            FROM m6_training.training_templates t
            WHERE t.id = ? AND t.status = 'active'
            """;

    private SearchDocument template(ResultSet rs) throws SQLException {
        String topic = rs.getString("topic");
        String level = rs.getString("training_level");
        return new SearchDocument(
                rs.getObject("id", UUID.class),
                SearchType.TEMPLATE.code(),
                rs.getObject("school_id", UUID.class),
                rs.getString("name"),
                joinNonBlank(" · ", topic, levelLabel(level)),
                "",
                rs.getString("status"),
                false,
                instant(rs, "updated_at"),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                rs.getObject("owner_account_id", UUID.class),
                meta(
                        "owner_role", rs.getString("owner_role"),
                        "training_level", level,
                        "topic", topic));
    }

    // ------------------------------------------------------------------ helpers

    private List<UUID> pageIds(String baseSql, boolean hasWhere, UUID after, int limit) {
        String sql;
        List<Object> args = new ArrayList<>();
        if (after == null) {
            sql = baseSql + " ORDER BY id LIMIT ?";
        } else {
            sql = baseSql + (hasWhere ? " AND " : " WHERE ") + "id > ? ORDER BY id LIMIT ?";
            args.add(after);
        }
        args.add(limit);
        return jdbc.query(sql,
                (rs, row) -> rs.getObject("id", UUID.class),
                args.toArray());
    }

    private List<UUID> uuidList(String value) {
        return readList(value).stream()
                .map(UUID::fromString)
                .toList();
    }

    private List<String> stringList(String value) {
        return readList(value);
    }

    private List<String> readList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(value, new TypeReference<List<String>>() { });
        } catch (RuntimeException exception) {
            return List.of();
        }
    }

    private static <T> Optional<T> first(List<T> values) {
        return values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? Instant.EPOCH : value.toInstant();
    }

    private static String joinNonBlank(String separator, Object... values) {
        List<String> parts = new ArrayList<>();
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            if (value instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    add(parts, item);
                }
            } else {
                add(parts, value);
            }
        }
        return String.join(separator, parts);
    }

    private static void add(List<String> parts, Object value) {
        if (value == null) {
            return;
        }
        String text = String.valueOf(value).trim();
        if (!text.isEmpty()) {
            parts.add(text);
        }
    }

    private static String modeLabel(String mode) {
        if (mode == null) {
            return null;
        }
        return switch (mode) {
            case "free" -> "自由试讲";
            case "scenario" -> "情景模拟";
            case "interview" -> "结构化面试";
            default -> mode;
        };
    }

    private static String levelLabel(String level) {
        if (level == null) {
            return null;
        }
        return switch (level) {
            case "progressive" -> "进阶训练";
            case "mock_exam" -> "模拟考试";
            default -> level;
        };
    }

    private static String statusLabel(String status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case "active" -> "启用中";
            case "archived" -> "已归档";
            case "published" -> "已发布";
            case "closed" -> "已关闭";
            case "pending" -> "待评测";
            case "running" -> "评测中";
            case "completed" -> "已完成";
            case "partial" -> "部分完成";
            case "failed" -> "评测失败";
            default -> status;
        };
    }

    private static Map<String, Object> meta(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            Object value = pairs[i + 1];
            if (value != null) {
                values.put(String.valueOf(pairs[i]), value);
            }
        }
        return values;
    }
}
