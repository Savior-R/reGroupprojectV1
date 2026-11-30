package com.shijiangtai.m1auth.infrastructure.scheduling;

import com.shijiangtai.m1auth.application.M1AnomalyDetector;
import com.shijiangtai.m1auth.application.M1AnomalyDetector.DetectionRun;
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
 * 异常登录检测调度器（方案 B）。
 *
 * <p>同样自持单 daemon 线程、test profile 排除。检测窗口按 {@code windowMinutes}
 * 对齐且告警写入幂等，因此重复触发不会重复发信。
 */
@Component
@Profile("!test")
public class M1AnomalyScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(M1AnomalyScheduler.class);

    private final M1AnomalyDetector detector;
    private final M1Properties properties;
    private final Clock clock;

    private ScheduledExecutorService executor;

    public M1AnomalyScheduler(
            M1AnomalyDetector detector, M1Properties properties, Clock clock) {
        this.detector = Objects.requireNonNull(detector, "detector");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.clock = Objects.requireNonNull(clock, "clock");
        M1Properties.Anomaly config = properties.anomaly();
        if (config.interval().isNegative() || config.interval().isZero()) {
            throw new IllegalArgumentException("m1.anomaly.interval must be positive");
        }
        if (config.initialDelay().isNegative()) {
            throw new IllegalArgumentException("m1.anomaly.initial-delay must not be negative");
        }
    }

    @PostConstruct
    public synchronized void start() {
        if (executor != null) {
            return;
        }
        M1Properties.Anomaly config = properties.anomaly();
        if (!config.enabled()) {
            log.info("M1 anomaly scheduler disabled");
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "m1-anomaly-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(
                this::runSafely,
                config.initialDelay().toMillis(),
                config.interval().toMillis(),
                TimeUnit.MILLISECONDS);
        log.info("M1 anomaly scheduler started: initialDelay={}, interval={}, "
                        + "failureThreshold={}, multiIpThreshold={}, windowMinutes={}",
                config.initialDelay(), config.interval(), config.failureThreshold(),
                config.multiIpThreshold(), config.windowMinutes());
    }

    /** 吞掉异常，保证 fixed-delay 调度在下一次继续。 */
    public void runSafely() {
        try {
            M1Properties.Anomaly config = properties.anomaly();
            DetectionRun run = detector.detect(
                    clock.instant(), config.failureThreshold(), config.multiIpThreshold(),
                    config.windowMinutes(), config.batchSize());
            log.info("M1 anomaly run: alerts={}, notified={}", run.alerts(), run.notified());
        } catch (RuntimeException exception) {
            log.error("M1 anomaly run failed", exception);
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
