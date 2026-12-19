package com.shijiangtai.shared.infrastructure.web;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Persistent REST idempotency store backed by {@code ops.idempotency_records} (02 §8.4).
 *
 * <p>Lifecycle of one {@code (scope, idempotency_key)} row:
 * <ol>
 *   <li>{@link #start} inserts an {@code in_progress} reservation, or reads the existing row;
 *       an expired / stale reservation is reclaimed and retried;</li>
 *   <li>the request executes only when the caller owns a fresh reservation;</li>
 *   <li>{@link #complete} stores the 2xx response for {@code ttl} (default 24 h);</li>
 *   <li>{@link #release} deletes the reservation after a non-2xx / failed attempt so the
 *       client may retry with the same key.</li>
 * </ol>
 */
@Component
public class IdempotencyStore {

    private static final String REQUEST_HASH_MISMATCH = "Idempotency-Key 已用于其他请求";
    private static final String IN_PROGRESS = "相同 Idempotency-Key 的请求正在处理中";
    private static final String CONFLICT_RETRY = "幂等键状态冲突，请稍后重试";

    private static final String INSERT_SQL = """
            INSERT INTO ops.idempotency_records
                (scope, idempotency_key, request_method, request_path, request_hash,
                 status, created_at, expires_at)
            VALUES
                (:scope, :key, :method, :path, :hash, 'in_progress', :now, :expiresAt)
            ON CONFLICT (scope, idempotency_key) DO NOTHING
            """;

    private static final String SELECT_SQL = """
            SELECT request_method, request_path, request_hash, status,
                   response_status, response_content_type, response_body,
                   created_at, expires_at
              FROM ops.idempotency_records
             WHERE scope = :scope AND idempotency_key = :key
            """;

    private static final String RECLAIM_SQL = """
            DELETE FROM ops.idempotency_records
             WHERE scope = :scope AND idempotency_key = :key
               AND (expires_at <= :now
                    OR (status = 'in_progress' AND created_at <= :staleBefore))
            """;

    private static final String COMPLETE_SQL = """
            UPDATE ops.idempotency_records
               SET status = 'completed',
                   response_status = :status,
                   response_content_type = :contentType,
                   response_body = :body,
                   completed_at = :now,
                   expires_at = :expiresAt
             WHERE scope = :scope AND idempotency_key = :key AND status = 'in_progress'
            """;

    private static final String RELEASE_SQL = """
            DELETE FROM ops.idempotency_records
             WHERE scope = :scope AND idempotency_key = :key AND status = 'in_progress'
            """;

    private static final RowMapper<Record> ROW_MAPPER = (rs, rowNum) -> new Record(
            rs.getString("request_method"),
            rs.getString("request_path"),
            rs.getString("request_hash"),
            rs.getString("status"),
            (Integer) rs.getObject("response_status"),
            rs.getString("response_content_type"),
            rs.getString("response_body"),
            instant(rs.getTimestamp("created_at")),
            instant(rs.getTimestamp("expires_at")));

    private final NamedParameterJdbcTemplate jdbc;
    private final IdempotencyProperties properties;

    public IdempotencyStore(
            NamedParameterJdbcTemplate jdbc, IdempotencyProperties properties) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    public StartResult start(
            String scope,
            String idempotencyKey,
            String method,
            String path,
            String requestHash,
            Instant now) {
        Instant staleBefore = now.minus(properties.inProgressTimeout());
        for (int attempt = 0; attempt < 3; attempt++) {
            MapSqlParameterSource insertParams = base(scope, idempotencyKey)
                    .addValue("method", method)
                    .addValue("path", path)
                    .addValue("hash", requestHash)
                    .addValue("now", Timestamp.from(now))
                    .addValue("expiresAt", Timestamp.from(now.plus(properties.ttl())));
            if (jdbc.update(INSERT_SQL, insertParams) == 1) {
                return StartResult.started();
            }

            List<Record> rows = jdbc.query(
                    SELECT_SQL, base(scope, idempotencyKey), ROW_MAPPER);
            if (rows.isEmpty()) {
                continue;
            }
            Record row = rows.get(0);
            boolean expired = !row.expiresAt().isAfter(now);
            boolean staleInProgress = "in_progress".equals(row.status())
                    && !row.createdAt().isAfter(staleBefore);
            if (expired || staleInProgress) {
                jdbc.update(RECLAIM_SQL, base(scope, idempotencyKey)
                        .addValue("now", Timestamp.from(now))
                        .addValue("staleBefore", Timestamp.from(staleBefore)));
                continue;
            }
            if (!row.requestHash().equals(requestHash)
                    || !row.requestMethod().equals(method)
                    || !row.requestPath().equals(path)) {
                return StartResult.conflict(REQUEST_HASH_MISMATCH);
            }
            if ("completed".equals(row.status())) {
                int status = row.responseStatus() == null ? 200 : row.responseStatus();
                return StartResult.replay(new StoredResponse(
                        status, row.responseContentType(), row.responseBody()));
            }
            return StartResult.conflict(IN_PROGRESS);
        }
        return StartResult.conflict(CONFLICT_RETRY);
    }

    public void complete(
            String scope,
            String idempotencyKey,
            int status,
            String contentType,
            String body,
            Instant now) {
        jdbc.update(COMPLETE_SQL, base(scope, idempotencyKey)
                .addValue("status", status)
                .addValue("contentType", contentType)
                .addValue("body", body)
                .addValue("now", Timestamp.from(now))
                .addValue("expiresAt", Timestamp.from(now.plus(properties.ttl()))));
    }

    public void release(String scope, String idempotencyKey) {
        jdbc.update(RELEASE_SQL, base(scope, idempotencyKey));
    }

    public Duration ttl() {
        return properties.ttl();
    }

    private static MapSqlParameterSource base(String scope, String key) {
        return new MapSqlParameterSource()
                .addValue("scope", scope)
                .addValue("key", key);
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? Instant.EPOCH : timestamp.toInstant();
    }

    public enum StartOutcome {
        STARTED,
        REPLAY,
        CONFLICT
    }

    public record StoredResponse(int status, String contentType, String body) {
    }

    public record StartResult(StartOutcome outcome, StoredResponse response, String message) {

        public static StartResult started() {
            return new StartResult(StartOutcome.STARTED, null, null);
        }

        public static StartResult replay(StoredResponse response) {
            return new StartResult(StartOutcome.REPLAY, response, null);
        }

        public static StartResult conflict(String message) {
            return new StartResult(StartOutcome.CONFLICT, null, message);
        }
    }

    private record Record(
            String requestMethod,
            String requestPath,
            String requestHash,
            String status,
            Integer responseStatus,
            String responseContentType,
            String responseBody,
            Instant createdAt,
            Instant expiresAt) {
    }
}
