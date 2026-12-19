package com.shijiangtai.m1auth.infrastructure.persistence;

import com.shijiangtai.m1auth.application.SystemDashboardView;
import com.shijiangtai.m1auth.application.port.SystemDashboardQuery;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 系统数据大屏只读聚合实现（跨 schema 只读查询）。
 *
 * <p>M2—M7 表只在此处按统计口径只读聚合；不写业务表，不返回个人明细。
 */
@Repository
public class JdbcSystemDashboardQuery implements SystemDashboardQuery {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcSystemDashboardQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SystemDashboardView overview(int days, Instant generatedAt) {
        Map<String, Long> accountsByRole = grouped("""
                SELECT t.code, count(*)
                FROM m1_auth.accounts a
                JOIN m1_auth.account_types t ON t.id = a.account_type_id
                GROUP BY t.code
                ORDER BY t.code
                """);
        Map<String, Long> coursesByStatus = grouped("""
                SELECT status, count(*) FROM m2_course.courses GROUP BY status
                """);
        Map<String, Long> tasksByStatus = grouped("""
                SELECT status, count(*) FROM m3_classroom.tasks GROUP BY status
                """);
        Map<String, Long> evaluationsByStatus = grouped("""
                SELECT status, count(*) FROM m4_eval.evaluations GROUP BY status
                """);
        Map<String, Long> tasksByMode = grouped("""
                SELECT mode, count(*)
                FROM m3_classroom.tasks
                WHERE status <> 'deleted'
                GROUP BY mode
                ORDER BY mode
                """);

        long accounts = sum(accountsByRole);
        long activeCourses = coursesByStatus.getOrDefault("active", 0L);
        long archivedCourses = coursesByStatus.getOrDefault("archived", 0L);
        long publishedTasks = tasksByStatus.getOrDefault("published", 0L);
        long closedTasks = tasksByStatus.getOrDefault("closed", 0L);
        long evaluations = sum(evaluationsByStatus);
        long pendingEvaluations = evaluationsByStatus.getOrDefault("pending", 0L)
                + evaluationsByStatus.getOrDefault("running", 0L);

        SystemDashboardView.Counts counts = new SystemDashboardView.Counts(
                sortedCount("SELECT count(*) FROM m1_auth.schools"),
                accounts,
                accountsByRole.getOrDefault("student", 0L),
                accountsByRole.getOrDefault("teacher", 0L),
                accountsByRole.getOrDefault("admin", 0L),
                accountsByRole.getOrDefault("system_admin", 0L),
                activeCourses + archivedCourses,
                activeCourses,
                archivedCourses,
                publishedTasks + closedTasks,
                publishedTasks,
                closedTasks,
                sortedCount("SELECT count(*) FROM m3_classroom.sessions"),
                sortedCount("SELECT count(*) FROM m3_classroom.submissions"),
                evaluations,
                evaluationsByStatus.getOrDefault("completed", 0L),
                evaluationsByStatus.getOrDefault("partial", 0L),
                evaluationsByStatus.getOrDefault("failed", 0L),
                pendingEvaluations,
                sortedCount("SELECT count(*) FROM m6_training.training_records"),
                sortedCount("SELECT count(*) FROM m5_question.questions"));

        Trend accountsTrend = trend("m1_auth.accounts", "created_at", days);
        Trend coursesTrend = trend("m2_course.courses", "created_at", days);
        Trend submissionsTrend = trend("m3_classroom.submissions", "submitted_at", days);
        Trend evaluationsTrend = trend("m4_eval.evaluations", "created_at", days);

        SystemDashboardView.Trends trends = new SystemDashboardView.Trends(
                accountsTrend.labels(),
                accountsTrend.values(),
                coursesTrend.values(),
                submissionsTrend.values(),
                evaluationsTrend.values());

        return new SystemDashboardView(
                generatedAt,
                days,
                counts,
                trends,
                toItems(accountsByRole),
                toItems(tasksByMode),
                toItems(evaluationsByStatus),
                topSchools());
    }

    private long sortedCount(String sql) {
        Long value = jdbc.queryForObject(sql, Map.of(), Long.class);
        return value == null ? 0L : value;
    }

    private Map<String, Long> grouped(String sql) {
        Map<String, Long> result = new LinkedHashMap<>();
        jdbc.query(sql, rs -> {
            result.put(rs.getString(1), rs.getLong(2));
        });
        return result;
    }

    private static long sum(Map<String, Long> values) {
        return values.values().stream().mapToLong(Long::longValue).sum();
    }

    private static List<SystemDashboardView.MetricItem> toItems(Map<String, Long> values) {
        List<SystemDashboardView.MetricItem> items = new ArrayList<>();
        values.forEach((key, value) -> items.add(new SystemDashboardView.MetricItem(key, value)));
        return List.copyOf(items);
    }

    private List<SystemDashboardView.SchoolRanking> topSchools() {
        return jdbc.query("""
                SELECT s.id, s.name,
                       (SELECT count(*)
                          FROM m1_auth.accounts a
                         WHERE a.school_id = s.id
                            OR EXISTS (
                                SELECT 1 FROM m1_auth.school_admins sa
                                 WHERE sa.school_id = s.id
                                   AND sa.account_id = a.id
                                   AND sa.status = 'active')) AS accounts,
                       (SELECT count(*) FROM m2_course.courses c
                         WHERE c.school_id = s.id) AS courses,
                       (SELECT count(*)
                          FROM m3_classroom.submissions sub
                          JOIN m3_classroom.tasks t ON t.id = sub.task_id
                          JOIN m2_course.courses c ON c.id = t.course_id
                         WHERE c.school_id = s.id) AS submissions
                  FROM m1_auth.schools s
                 ORDER BY submissions DESC, accounts DESC, s.name ASC
                 LIMIT 5
                """, (rs, rowNum) -> new SystemDashboardView.SchoolRanking(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getLong("accounts"),
                rs.getLong("courses"),
                rs.getLong("submissions")));
    }

    private Trend trend(String table, String dateColumn, int days) {
        String sql = """
                WITH days AS (
                    SELECT generate_series(
                        (now() AT TIME ZONE 'UTC')::date - (:days - 1),
                        (now() AT TIME ZONE 'UTC')::date,
                        interval '1 day'
                    )::date AS day
                ),
                counts AS (
                    SELECT (%s AT TIME ZONE 'UTC')::date AS day, count(*) AS cnt
                    FROM %s
                    WHERE (%s AT TIME ZONE 'UTC')::date
                          >= (now() AT TIME ZONE 'UTC')::date - (:days - 1)
                    GROUP BY 1
                )
                SELECT to_char(d.day, 'YYYY-MM-DD') AS label, COALESCE(c.cnt, 0) AS value
                FROM days d
                LEFT JOIN counts c ON c.day = d.day
                ORDER BY d.day
                """.formatted(dateColumn, table, dateColumn);
        List<String> labels = new ArrayList<>();
        List<Long> values = new ArrayList<>();
        jdbc.query(sql, Map.of("days", days), rs -> {
            labels.add(rs.getString("label"));
            values.add(rs.getLong("value"));
        });
        return new Trend(List.copyOf(labels), List.copyOf(values));
    }

    private record Trend(List<String> labels, List<Long> values) {
    }
}
