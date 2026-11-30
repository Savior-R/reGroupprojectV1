package com.shijiangtai.m1auth.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.shijiangtai.m1auth.domain.M1OpsRepository;
import com.shijiangtai.m1auth.domain.M1OpsRepository.FailureCluster;
import com.shijiangtai.m1auth.domain.M1OpsRepository.MultiIpCluster;
import com.shijiangtai.m1auth.domain.M1OpsRepository.SecurityAlert;
import com.shijiangtai.m3classroom.persistence.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class M1OpsRepositoryIT extends PostgresIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:35:00Z");

    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @Autowired
    private JdbcM1OpsRepository repository;

    private UUID accountId;

    @BeforeEach
    void pickAccount() {
        accountId = jdbc.queryForObject(
                "select id from m1_auth.accounts limit 1", Map.of(), UUID.class);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from m1_auth.security_alerts where detail like 'opsit-%'", Map.of());
        jdbc.update("""
                delete from m1_auth.auth_login_events
                where user_agent = 'opsit-agent' or ip in ('10.99.0.1'::inet,
                      '10.99.0.2'::inet, '10.99.0.3'::inet, '10.99.0.4'::inet)
                """, Map.of());
        jdbc.update("delete from m1_auth.email_login_codes where email like 'opsit-%'", Map.of());
    }

    /*
     * 清理方法是全局语义（生产上按表清理），测试库里可能有其他用例留下的历史行，
     * 因此不能用「累计删除数」判断目标行数量；改为验证「单批上限生效」+
     * 「该删的删干净、不该删的保留」。
     */

    @Test
    void deletesOnlyConsumedCodesPastCutoffInBatches() {
        for (int i = 0; i < 5; i++) {
            insertCode("opsit-old-" + i + "@example.com", NOW.minus(Duration.ofDays(40)), true);
        }
        insertCode("opsit-recent@example.com", NOW.minus(Duration.ofDays(1)), true);

        int first = repository.deleteConsumedCodesBefore(NOW.minus(Duration.ofDays(30)), 2);
        assertThat(first).isEqualTo(2);

        while (repository.deleteConsumedCodesBefore(NOW.minus(Duration.ofDays(30)), 2) == 2) {
            // 继续清空，避免影响后续断言
        }

        assertThat(countCodes("opsit-old-%@example.com")).isZero();
        assertThat(countCodes("opsit-recent@example.com")).isEqualTo(1);
    }

    @Test
    void deletesExpiredUnusedCodesButKeepsConsumedAndValid() {
        for (int i = 0; i < 3; i++) {
            insertCode("opsit-expired-" + i + "@example.com", NOW.minus(Duration.ofHours(1)), false);
        }
        insertCode("opsit-valid@example.com", NOW.plus(Duration.ofHours(1)), false);
        insertCode("opsit-consumed@example.com", NOW.minus(Duration.ofHours(1)), true);

        int first = repository.deleteExpiredUnusedCodes(NOW, 2);
        assertThat(first).isEqualTo(2);

        while (repository.deleteExpiredUnusedCodes(NOW, 2) == 2) {
            // 继续清空
        }

        assertThat(countCodes("opsit-expired-%@example.com")).isZero();
        assertThat(countCodes("opsit-valid@example.com")).isEqualTo(1);
        assertThat(countCodes("opsit-consumed@example.com")).isEqualTo(1);
    }

    @Test
    void deletesAuditEventsPastRetentionOnly() {
        for (int i = 0; i < 4; i++) {
            insertEvent("10.99.0.1", NOW.minus(Duration.ofDays(200)), true);
        }
        insertEvent("10.99.0.2", NOW.minus(Duration.ofDays(1)), true);

        int first = repository.deleteAuditEventsBefore(NOW.minus(Duration.ofDays(180)), 2);
        assertThat(first).isEqualTo(2);

        while (repository.deleteAuditEventsBefore(NOW.minus(Duration.ofDays(180)), 2) == 2) {
            // 继续清空
        }

        assertThat(countEvents("10.99.0.1")).isZero();
        assertThat(countEvents("10.99.0.2")).isEqualTo(1);
    }

    @Test
    void clustersFailuresByIdentityAndIpAndAlertsAreIdempotent() {
        for (int i = 0; i < 3; i++) {
            insertEvent("10.99.0.1", NOW.minusSeconds(60), false);
        }
        insertEvent("10.99.0.2", NOW.minusSeconds(30), false);

        var clusters = repository.findFailureClusters(NOW.minus(Duration.ofMinutes(5)), 3, 10);

        assertThat(clusters).hasSize(1);
        FailureCluster cluster = clusters.get(0);
        assertThat(cluster.accountId()).isEqualTo(accountId);
        assertThat(cluster.ip()).isEqualTo("10.99.0.1");
        assertThat(cluster.failures()).isEqualTo(3);

        SecurityAlert alert = new SecurityAlert(
                accountId, "repeated_failure", "password", "10.99.0.1",
                "opsit-重复的失败登录", NOW.minus(Duration.ofMinutes(5)));
        var first = repository.saveAlert(alert);
        var second = repository.saveAlert(alert);
        assertThat(first).isPresent();
        assertThat(second).isEmpty();

        repository.markAlertNotified(first.get());
        Boolean notified = jdbc.queryForObject("""
                select email_sent from m1_auth.security_alerts where id = :id
                """, Map.of("id", first.get()), Boolean.class);
        assertThat(notified).isTrue();
    }

    @Test
    void clustersDistinctIpsForSuccessfulLogins() {
        insertEvent("10.99.0.1", NOW.minusSeconds(60), true);
        insertEvent("10.99.0.2", NOW.minusSeconds(50), true);
        insertEvent("10.99.0.3", NOW.minusSeconds(40), true);
        insertEvent("10.99.0.4", NOW.minusSeconds(30), false);

        var clusters = repository.findMultiIpSuccessClusters(
                NOW.minus(Duration.ofMinutes(5)), 3, 10);

        assertThat(clusters).hasSize(1);
        MultiIpCluster cluster = clusters.get(0);
        assertThat(cluster.accountId()).isEqualTo(accountId);
        assertThat(cluster.distinctIps()).isEqualTo(3);
    }

    private void insertCode(String email, Instant createdAt, boolean consumed) {
        jdbc.update("""
                insert into m1_auth.email_login_codes
                    (id, email, code_hash, purpose, expires_at, attempts, consumed_at, created_at)
                values
                    (:id, :email, 'hash', 'login', :expiresAt, 0, :consumedAt, :createdAt)
                """, new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("email", email)
                        .addValue("expiresAt",
                                createdAt.plus(Duration.ofMinutes(5)).atOffset(java.time.ZoneOffset.UTC))
                        .addValue("consumedAt", consumed
                                ? createdAt.atOffset(java.time.ZoneOffset.UTC) : null)
                        .addValue("createdAt", createdAt.atOffset(java.time.ZoneOffset.UTC)));
    }

    private void insertEvent(String ip, Instant createdAt, boolean success) {
        jdbc.update("""
                insert into m1_auth.auth_login_events
                    (id, account_id, method, success, ip, user_agent, created_at, event_type)
                values
                    (:id, :accountId, 'password', :success, :ip::inet, 'opsit-agent',
                     :createdAt, 'login')
                """, new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("accountId", accountId)
                        .addValue("success", success)
                        .addValue("ip", ip)
                        .addValue("createdAt", createdAt.atOffset(java.time.ZoneOffset.UTC)));
    }

    private int countCodes(String emailLike) {
        return jdbc.queryForObject(
                "select count(*) from m1_auth.email_login_codes where email like :email",
                Map.of("email", emailLike), Integer.class);
    }

    private int countEvents(String ip) {
        return jdbc.queryForObject(
                "select count(*) from m1_auth.auth_login_events where ip = :ip::inet",
                Map.of("ip", ip), Integer.class);
    }
}
