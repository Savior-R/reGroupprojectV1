package com.shijiangtai.m1auth.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * M1 定时运维的数据访问（改进建议 §4 方案 A / B）。
 *
 * <p>删除一律按批次进行，调用方循环到不足一批为止，避免长事务锁表。
 */
public interface M1OpsRepository {

    /** 删除 {@code cutoff} 之前已消费的验证码，返回实际删除行数。 */
    int deleteConsumedCodesBefore(Instant cutoff, int batchSize);

    /** 删除已过期且未消费的验证码，返回实际删除行数。 */
    int deleteExpiredUnusedCodes(Instant now, int batchSize);

    /** 删除保留期外的审计事件，返回实际删除行数。 */
    int deleteAuditEventsBefore(Instant cutoff, int batchSize);

    /** 窗口内同账号同 IP 失败次数达到阈值的聚类。 */
    List<FailureCluster> findFailureClusters(Instant since, int threshold, int limit);

    /** 窗口内同账号从不同 IP 成功登录的聚类。 */
    List<MultiIpCluster> findMultiIpSuccessClusters(Instant since, int threshold, int limit);

    /**
     * 幂等写入告警，返回新告警 id；同一
     * {@code (accountId, alertType, windowStart)} 重复写入返回 empty。
     */
    Optional<UUID> saveAlert(SecurityAlert alert);

    /** 标记告警通知已送达。 */
    void markAlertNotified(UUID alertId);

    record FailureCluster(UUID accountId, String ip, long failures) {
    }

    record MultiIpCluster(UUID accountId, long distinctIps) {
    }

    record SecurityAlert(
            UUID accountId,
            String alertType,
            String method,
            String ip,
            String detail,
            Instant windowStart) {
    }
}
