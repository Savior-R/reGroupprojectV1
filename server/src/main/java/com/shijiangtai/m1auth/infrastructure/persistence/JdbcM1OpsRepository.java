package com.shijiangtai.m1auth.infrastructure.persistence;

import com.shijiangtai.m1auth.domain.M1OpsRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** M1 定时运维的 JDBC 实现：批量删除限量、告警写入幂等。 */
@Repository
public class JdbcM1OpsRepository implements M1OpsRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcM1OpsRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int deleteConsumedCodesBefore(Instant cutoff, int batchSize) {
        return jdbc.update("""
                delete from m1_auth.email_login_codes
                where id in (
                    select id from m1_auth.email_login_codes
                    where consumed_at is not null and consumed_at < :cutoff
                    order by consumed_at limit :batchSize
                )
                """, Map.of("cutoff", cutoff.atOffset(java.time.ZoneOffset.UTC), "batchSize", batchSize));
    }

    @Override
    public int deleteExpiredUnusedCodes(Instant now, int batchSize) {
        return jdbc.update("""
                delete from m1_auth.email_login_codes
                where id in (
                    select id from m1_auth.email_login_codes
                    where consumed_at is null and expires_at < :now
                    order by expires_at limit :batchSize
                )
                """, Map.of("now", now.atOffset(java.time.ZoneOffset.UTC), "batchSize", batchSize));
    }

    @Override
    public int deleteAuditEventsBefore(Instant cutoff, int batchSize) {
        return jdbc.update("""
                delete from m1_auth.auth_login_events
                where id in (
                    select id from m1_auth.auth_login_events
                    where created_at < :cutoff
                    order by created_at limit :batchSize
                )
                """, Map.of("cutoff", cutoff.atOffset(java.time.ZoneOffset.UTC), "batchSize", batchSize));
    }

    @Override
    public List<FailureCluster> findFailureClusters(Instant since, int threshold, int limit) {
        return jdbc.query("""
                select account_id, host(ip) as ip, count(*) as failures
                from m1_auth.auth_login_events
                where created_at >= :since and success = false and account_id is not null
                group by account_id, host(ip)
                having count(*) >= :threshold
                order by failures desc
                limit :limit
                """, new MapSqlParameterSource()
                        .addValue("since", since.atOffset(java.time.ZoneOffset.UTC))
                        .addValue("threshold", threshold)
                        .addValue("limit", limit),
                (rs, row) -> new FailureCluster(
                        rs.getObject("account_id", UUID.class),
                        rs.getString("ip"),
                        rs.getLong("failures")));
    }

    @Override
    public List<MultiIpCluster> findMultiIpSuccessClusters(
            Instant since, int threshold, int limit) {
        return jdbc.query("""
                select account_id, count(distinct host(ip)) as distinct_ips
                from m1_auth.auth_login_events
                where created_at >= :since and success = true and account_id is not null
                  and ip is not null
                group by account_id
                having count(distinct host(ip)) >= :threshold
                order by distinct_ips desc
                limit :limit
                """, new MapSqlParameterSource()
                        .addValue("since", since.atOffset(java.time.ZoneOffset.UTC))
                        .addValue("threshold", threshold)
                        .addValue("limit", limit),
                (rs, row) -> new MultiIpCluster(
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("distinct_ips")));
    }

    @Override
    public Optional<UUID> saveAlert(SecurityAlert alert) {
        UUID id = UUID.randomUUID();
        int inserted = jdbc.update("""
                insert into m1_auth.security_alerts
                    (id, account_id, alert_type, method, ip, detail, window_start, email_sent)
                values
                    (:id, :accountId, :alertType, :method, :ip, :detail, :windowStart, false)
                on conflict (account_id, alert_type, window_start) do nothing
                """, new MapSqlParameterSource()
                        .addValue("id", id)
                        .addValue("accountId", alert.accountId())
                        .addValue("alertType", alert.alertType())
                        .addValue("method", alert.method())
                        // inet 列接受字符串；空串需转 null，否则 PostgreSQL 拒绝
                        .addValue("ip", alert.ip() == null || alert.ip().isBlank()
                                ? null : alert.ip())
                        .addValue("detail", alert.detail())
                        .addValue("windowStart", alert.windowStart().atOffset(java.time.ZoneOffset.UTC)));
        return inserted == 1 ? Optional.of(id) : Optional.empty();
    }

    @Override
    public void markAlertNotified(UUID alertId) {
        jdbc.update("""
                update m1_auth.security_alerts set email_sent = true where id = :id
                """, Map.of("id", alertId));
    }
}
