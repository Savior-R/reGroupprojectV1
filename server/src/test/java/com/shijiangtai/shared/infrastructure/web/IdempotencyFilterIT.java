package com.shijiangtai.shared.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.shijiangtai.m2course.persistence.M2PostgresIT;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * REST Idempotency-Key 集成测试（02 §8.4）：真实 PostgreSQL + Flyway V28 + 完整安全过滤链。
 */
@AutoConfigureMockMvc
class IdempotencyFilterIT extends M2PostgresIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private IdempotencyStore store;

    @BeforeEach
    void cleanIdempotencyRecords() {
        jdbc.update("DELETE FROM ops.idempotency_records", new MapSqlParameterSource());
    }

    @Test
    void duplicateCreateWithSameKeyReplaysResponseAndWritesOnlyOneCourse() throws Exception {
        String key = "create-course-" + UUID.randomUUID();
        String name = "幂等建课-" + UUID.randomUUID();
        String body = courseBody(name);

        MvcResult first = mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name))
                .andReturn();
        String firstBody = first.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String courseId = JsonPath.read(firstBody, "$.id");

        MvcResult second = mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(courseId))
                .andReturn();

        assertThat(second.getResponse().getHeader(IdempotencyFilter.REPLAYED_HEADER))
                .isEqualTo("true");
        assertThat(second.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(firstBody);
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM m2_course.courses WHERE name = :name",
                new MapSqlParameterSource("name", name), Integer.class);
        assertThat(count).isEqualTo(1);
        java.util.Map<String, Object> row = jdbc.queryForMap(
                "SELECT status, response_status, expires_at, completed_at "
                        + "FROM ops.idempotency_records WHERE scope = :scope AND idempotency_key = :key",
                new MapSqlParameterSource()
                        .addValue("scope", "account:" + TEACHER)
                        .addValue("key", key));
        assertThat(row.get("status")).isEqualTo("completed");
        assertThat(row.get("response_status")).isEqualTo(201);
        assertThat(((Timestamp) row.get("expires_at")).toInstant())
                .isAfter(((Timestamp) row.get("completed_at")).toInstant().plusSeconds(23 * 3600L));
    }

    @Test
    void reuseKeyWithDifferentPayloadReturns409IdempotencyConflict() throws Exception {
        String key = "conflict-" + UUID.randomUUID();
        String firstBody = courseBody("幂等冲突一-" + UUID.randomUUID());
        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(firstBody))
                .andExpect(status().isCreated());

        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(courseBody("幂等冲突二-" + UUID.randomUUID())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void non2xxResponseIsNotCachedAndSameKeyCanBeRetried() throws Exception {
        String key = "retry-" + UUID.randomUUID();

        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        String name = "重试成功-" + UUID.randomUUID();
        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(courseBody(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
    }

    @Test
    void inProgressKeyReturns409AndStaleReservationCanBeReclaimed() throws Exception {
        String key = "inflight-" + UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO ops.idempotency_records
                    (scope, idempotency_key, request_method, request_path, request_hash,
                     status, created_at, expires_at)
                VALUES
                    (:scope, :key, 'POST', '/api/v1/courses', 'other-hash',
                     'in_progress', :now, :expiresAt)
                """, new MapSqlParameterSource()
                .addValue("scope", "account:" + TEACHER)
                .addValue("key", key)
                .addValue("now", Timestamp.from(now))
                .addValue("expiresAt", Timestamp.from(now.plusSeconds(3600))));

        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(courseBody("处理中-" + UUID.randomUUID())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        jdbc.update("""
                UPDATE ops.idempotency_records
                   SET created_at = :stale
                 WHERE scope = :scope AND idempotency_key = :key
                """, new MapSqlParameterSource()
                .addValue("scope", "account:" + TEACHER)
                .addValue("key", key)
                .addValue("stale", Timestamp.from(now.minusSeconds(600))));

        String name = "接管成功-" + UUID.randomUUID();
        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(courseBody(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
    }

    @Test
    void expiredCompletedKeyIsReclaimedAndExecutedAgain() throws Exception {
        String key = "expired-" + UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO ops.idempotency_records
                    (scope, idempotency_key, request_method, request_path, request_hash,
                     status, response_status, response_content_type, response_body,
                     created_at, completed_at, expires_at)
                VALUES
                    (:scope, :key, 'POST', '/api/v1/courses', 'old-hash',
                     'completed', 201, 'application/json', '{"id":"stale"}',
                     :past, :past, :expiredAt)
                """, new MapSqlParameterSource()
                .addValue("scope", "account:" + TEACHER)
                .addValue("key", key)
                .addValue("past", Timestamp.from(now.minusSeconds(2 * 86400)))
                .addValue("expiredAt", Timestamp.from(now.minusSeconds(3600))));

        String name = "过期重放-" + UUID.randomUUID();
        mockMvc.perform(withKey(as(post("/api/v1/courses")), key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(courseBody(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.id").value(org.hamcrest.Matchers.not("stale")));
    }

    @Test
    void storeLifecycleStartsConflictsCompletesReplaysAndReleases() {
        String scope = "account:" + UUID.randomUUID();
        String key = "store-" + UUID.randomUUID();
        Instant now = Instant.now();

        assertThat(store.start(scope, key, "POST", "/api/v1/courses", "hash-1", now).outcome())
                .isEqualTo(IdempotencyStore.StartOutcome.STARTED);
        assertThat(store.start(scope, key, "POST", "/api/v1/courses", "hash-1", now).outcome())
                .isEqualTo(IdempotencyStore.StartOutcome.CONFLICT);
        assertThat(store.start(scope, key, "POST", "/api/v1/courses", "hash-2", now).outcome())
                .isEqualTo(IdempotencyStore.StartOutcome.CONFLICT);

        store.complete(scope, key, 201, "application/json", "{\"ok\":true}", now);
        IdempotencyStore.StartResult replay =
                store.start(scope, key, "POST", "/api/v1/courses", "hash-1", now.plusSeconds(10));
        assertThat(replay.outcome()).isEqualTo(IdempotencyStore.StartOutcome.REPLAY);
        assertThat(replay.response().status()).isEqualTo(201);
        assertThat(replay.response().contentType()).isEqualTo("application/json");
        assertThat(replay.response().body()).isEqualTo("{\"ok\":true}");

        String key2 = "store-release-" + UUID.randomUUID();
        assertThat(store.start(scope, key2, "POST", "/api/v1/courses", "hash", now).outcome())
                .isEqualTo(IdempotencyStore.StartOutcome.STARTED);
        store.release(scope, key2);
        assertThat(store.start(scope, key2, "POST", "/api/v1/courses", "hash", now).outcome())
                .isEqualTo(IdempotencyStore.StartOutcome.STARTED);
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder) {
        return builder.header("X-Account-Id", TEACHER.toString())
                .header("X-School-Id", SCHOOL.toString())
                .header("X-Account-Type", "TEACHER");
    }

    private static MockHttpServletRequestBuilder withKey(
            MockHttpServletRequestBuilder builder, String key) {
        return builder.header(IdempotencyFilter.HEADER_NAME, key);
    }

    private static String courseBody(String name) {
        return """
                {"name": "%s", "major_ids": ["%s"], "end_at": "2030-01-01T00:00:00Z"}
                """.formatted(name, MAJOR);
    }
}
