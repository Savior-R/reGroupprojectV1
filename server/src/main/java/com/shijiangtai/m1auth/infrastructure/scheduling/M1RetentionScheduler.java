package com.shijiangtai.m1auth.infrastructure.scheduling;

import com.shijiangtai.m1auth.application.M1RetentionService;
import com.shijiangtai.m1auth.application.M1RetentionService.RetentionRun;
import com.shijiangtai.m1auth.infrastructure.config.M1Properties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 数据保留期清理调度器（方案 A）。
 *
 * <p>与 {@code RecordingRetentionScheduler} 同构：自持单 daemon 线程，不启用
 * {@code @EnableScheduling}，由 context 生命周期确定性关闭。test profile 排除，
 * 防止后台线程在用例运行期间删除数据。
 */
@Component
@Profile("!test")
public class M1RetentionScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(M1RetentionScheduler.class);

    private final M1RetentionService service;
    private final M1Properties properties;
    private final Clock clock;

    private ScheduledExecutorService executor;

    public M1RetentionScheduler(
            M1RetentionService service, M1Properties properties, Clock clock) {
        this.service = Objects.requireNonNull(service, "service");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
        M1Properties.Retention config = properties.retention();
        if (config.interval().isNegative() || config.interval().isZero()) {
            throw new IllegalArgumentException("m1.retention.interval must be positive");
        }
        if (config.initialDelay().isNegative()) {
            throw new IllegalArgumentException("m1.retention.initial-delay must not be negative");
        }
    }

    @PostConstruct
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        M1Properties.Retention config = properties.retention();
        if (!config.enabled()) {
            log.info("M1 retention scheduler disabled");
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "m1-retention-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::runSafely,
                config.initialDelay().toMillis(),
                config.interval().toMillis(),
                TimeUnit.MILLISECONDS);
        log.info("M1 retention scheduler started: initialDelay={}, interval={}, auditDays={}, "
                        + "codeDays={}, batchSize={}",
                config.initialDelay(), config.interval(), config.auditDays(),
                config.codeDays(), config.batchSize());
    }

    /** 吞掉异常，保证 fixed-delay 调度在下一次继续。 */
    public void runSafely() {
        try {
            M1Properties.Retention config = properties.retention();
            RetentionRun run = service.cleanup(
                    clock.instant(), config.auditDays(), config.codeDays(), config.batchSize());
            log.info("M1 retention run: expiredCodes={}, consumedCodes={}, auditEvents={}",
                    run.expiredCodes(), run.consumedCodes(), run.auditEvents());
        } catch (RuntimeException exception) {
            log.error("M1 retention run failed", exception);
        }
    }

    @PreDestroy
    @Override
    public void close() {
        ScheduledExecutorService current = executor;
        executor = null;
        if (current != null) {
            current.shutdownNow();
        }
    }
}
