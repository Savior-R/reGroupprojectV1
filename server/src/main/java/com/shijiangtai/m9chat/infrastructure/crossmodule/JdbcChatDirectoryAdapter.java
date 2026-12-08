package com.shijiangtai.m9chat.infrastructure.crossmodule;

import com.shijiangtai.m9chat.application.port.ChatDirectoryPort;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Read-only directory over {@code m1_auth} and {@code m2_course}. M9 never writes those schemas.
 *
 * <p>Eligibility for students / teachers is "same school + at least one active shared course".
 * Administrators may contact same-school teachers and administrators.
 */
@Repository
public class JdbcChatDirectoryAdapter implements ChatDirectoryPort {

    private static final String MY_COURSES = """
            WITH my_courses AS (
                SELECT course_id
                FROM m2_course.course_teachers
                WHERE account_id = :me AND status = 'active'
                UNION
                SELECT course_id
                FROM m2_course.course_students
                WHERE student_account_id = :me AND status = 'active'
            )
            """;

    private static final String CONTACT_COLUMNS = """
            SELECT DISTINCT a.id, a.username, t.code AS role_code, a.school_id
            FROM m1_auth.accounts a
            JOIN m1_auth.account_types t ON t.id = a.account_type_id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcChatDirectoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Contact> findEligibleContacts(
            UUID accountId, UUID schoolId, boolean admin, String query, int limit) {
        return findContacts(accountId, schoolId, admin, query, null, limit);
    }

    @Override
    public Optional<Contact> findEligibleContact(
            UUID accountId, UUID schoolId, boolean admin, UUID peerAccountId) {
        return findContacts(accountId, schoolId, admin, null, peerAccountId, 1)
                .stream().findFirst();
    }

    @Override
    public Map<UUID, DirectoryAccount> findAccounts(Collection<UUID> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, DirectoryAccount> result = new LinkedHashMap<>();
        jdbc.query("""
                        SELECT a.id, a.username, t.code AS role_code, a.school_id
                        FROM m1_auth.accounts a
                        JOIN m1_auth.account_types t ON t.id = a.account_type_id
                        WHERE a.id IN (:ids)
                        """,
                new MapSqlParameterSource("ids", accountIds),
                rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    result.put(id, new DirectoryAccount(
                            id,
                            rs.getString("username"),
                            rs.getString("role_code"),
                            rs.getObject("school_id", UUID.class)));
                });
        return result;
    }

    @Override
    public Map<UUID, List<SharedCourse>> sharedCourses(
            UUID accountId, Collection<UUID> peerIds) {
        if (peerIds == null || peerIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<SharedCourse>> result = new HashMap<>();
        jdbc.query(MY_COURSES + """
                        SELECT peer.account_id AS peer_id, c.id AS course_id, c.name
                        FROM (
                            SELECT course_id, account_id
                            FROM m2_course.course_teachers
                            WHERE status = 'active'
                            UNION ALL
                            SELECT course_id, student_account_id AS account_id
                            FROM m2_course.course_students
                            WHERE status = 'active'
                        ) peer
                        JOIN my_courses mc ON mc.course_id = peer.course_id
                        JOIN m2_course.courses c ON c.id = peer.course_id
                        WHERE peer.account_id IN (:peers)
                        ORDER BY c.name
                        """,
                new MapSqlParameterSource()
                        .addValue("me", accountId)
                        .addValue("peers", peerIds),
                rs -> {
                    UUID peerId = rs.getObject("peer_id", UUID.class);
                    result.computeIfAbsent(peerId, key -> new ArrayList<>())
                            .add(new SharedCourse(
                                    rs.getObject("course_id", UUID.class),
                                    rs.getString("name")));
                });
        return result;
    }

    private List<Contact> findContacts(
            UUID accountId,
            UUID schoolId,
            boolean admin,
            String query,
            UUID peerAccountId,
            int limit) {
        StringBuilder sql = new StringBuilder();
        if (!admin) {
            sql.append(MY_COURSES);
        }
        sql.append(CONTACT_COLUMNS)
                .append(" WHERE a.school_id = :schoolId AND a.id <> :me ");
        if (admin) {
            sql.append(" AND t.code IN ('teacher', 'admin') ");
        } else {
            sql.append("""
                     AND EXISTS (
                         SELECT 1 FROM my_courses mc
                         WHERE EXISTS (
                             SELECT 1 FROM m2_course.course_teachers ct
                             WHERE ct.course_id = mc.course_id
                               AND ct.account_id = a.id AND ct.status = 'active'
                         )
                         OR EXISTS (
                             SELECT 1 FROM m2_course.course_students cs
                             WHERE cs.course_id = mc.course_id
                               AND cs.student_account_id = a.id AND cs.status = 'active'
                         )
                     )
                    """);
        }
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("schoolId", schoolId)
                .addValue("me", accountId);
        String normalized = query == null ? "" : query.trim();
        if (!normalized.isEmpty()) {
            sql.append(" AND a.username ILIKE :query ");
            params.addValue("query", "%" + normalized + "%");
        }
        if (peerAccountId != null) {
            sql.append(" AND a.id = :peer ");
            params.addValue("peer", peerAccountId);
        }
        sql.append(" ORDER BY a.username LIMIT :limit ");
        params.addValue("limit", Math.max(1, Math.min(limit, 200)));

        List<DirectoryAccount> accounts = jdbc.query(
                sql.toString(),
                params,
                (rs, rowNum) -> new DirectoryAccount(
                        rs.getObject("id", UUID.class),
                        rs.getString("username"),
                        rs.getString("role_code"),
                        rs.getObject("school_id", UUID.class)));
        if (accounts.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<SharedCourse>> courses = admin
                ? Map.of()
                : sharedCourses(accountId, accounts.stream()
                        .map(DirectoryAccount::accountId).toList());
        return accounts.stream()
                .map(account -> new Contact(
                        account,
                        courses.getOrDefault(account.accountId(), List.of())))
                .toList();
    }
}
