package com.shijiangtai.m1auth.application;

import com.shijiangtai.m1auth.domain.M1OpsRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * M1 数据保留期清理（改进建议 §4 方案 A）。
 *
 * <p>登录审计按合规要求保留 180 天；已消费验证码保留 30 天；过期未消费验证码
 * 一旦过期即可清理。每批最多 {@code batchSize} 行，循环到不足一批为止，
 * 避免单条大事务长时间锁表拖慢登录路径。
 */
@Service
public class M1RetentionService {

    private static final Logger log = LoggerFactory.getLogger(M1RetentionService.class);

    private final M1OpsRepository repository;

    public M1RetentionService(M1OpsRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    /** 执行一次完整 sweep，返回三类删除行数。 */
    public RetentionRun cleanup(Instant now, int auditDays, int codeDays, int batchSize) {
        Objects.requireNonNull(now, "now");
        if (auditDays <= 0 || codeDays <= 0 || batchSize <= 0) {
            throw new IllegalArgumentException(
                    "auditDays / codeDays / batchSize must be positive");
        }

        int codes = deleteInBatches(
                batch -> repository.deleteExpiredUnusedCodes(now, batch), batchSize);
        int consumed = deleteInBatches(
                batch -> repository.deleteConsumedCodesBefore(now.minus(Duration.ofDays(codeDays)),
                        batch), batchSize);
        int audits = deleteInBatches(
                batch -> repository.deleteAuditEventsBefore(now.minus(Duration.ofDays(auditDays)),
                        batch), batchSize);

        RetentionRun run = new RetentionRun(codes, consumed, audits);
        log.info("M1 retention sweep: expiredCodes={}, consumedCodes={}, auditEvents={}",
                run.expiredCodes(), run.consumedCodes(), run.auditEvents());
        return run;
    }

    /** 反复删除直到某批不足上限；单批失败向上抛出，由调度器的 runSafely 兜底。 */
    private int deleteInBatches(java.util.function.IntFunction<Integer> delete, int batchSize) {
        int total = 0;
        while (true) {
            int deleted = delete.apply(batchSize);
            total += deleted;
            if (deleted < batchSize) {
                return total;
            }
        }
    }

    public record RetentionRun(int expiredCodes, int consumedCodes, int auditEvents) {
    }
}
