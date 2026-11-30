package com.shijiangtai.m1auth.infrastructure.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m1auth.application.M1AnomalyDetector;
import com.shijiangtai.m1auth.application.M1AnomalyDetector.DetectionRun;
import com.shijiangtai.m1auth.infrastructure.config.M1Properties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class M1AnomalySchedulerTest {

    private static final Instant NOW = Instant.parse("2026-11-30T01:02:03Z");

    @Test
    void propertiesApplySafeDefaults() {
        M1Properties.Anomaly defaults = new M1Properties.Anomaly(
                null, null, null, null, null, null, null);

        assertThat(defaults.enabled()).isTrue();
        assertThat(defaults.initialDelay()).isEqualTo(Duration.ofMinutes(2));
        assertThat(defaults.interval()).isEqualTo(Duration.ofMinutes(10));
        assertThat(defaults.failureThreshold()).isEqualTo(10);
        assertThat(defaults.windowMinutes()).isEqualTo(10);
        assertThat(defaults.multiIpThreshold()).isEqualTo(3);
        assertThat(defaults.batchSize()).isEqualTo(200);
    }

    @Test
    void disabledSchedulerDoesNotStartAndCloseIsIdempotent() throws InterruptedException {
        M1AnomalyDetector detector = mock(M1AnomalyDetector.class);
        CountDownLatch called = new CountDownLatch(1);
        when(detector.detect(any(), any(Integer.class), any(Integer.class),
                any(Integer.class), any(Integer.class))).thenAnswer(invocation -> {
                    called.countDown();
                    return new DetectionRun(0, 0);
                });
        M1AnomalyScheduler scheduler = new M1AnomalyScheduler(
                detector,
                new M1Properties(null, null, null, null, null, null,
                        new M1Properties.Anomaly(
                                false, Duration.ofMillis(10), Duration.ofMillis(10),
                                10, 10, 3, 200)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        scheduler.start();

        assertThat(called.await(200, TimeUnit.MILLISECONDS)).isFalse();
        verifyNoInteractions(detector);
        assertThatCode(scheduler::close).doesNotThrowAnyException();
        assertThatCode(scheduler::close).doesNotThrowAnyException();
    }

    @Test
    void runSafelyPassesConfiguredParameters() {
        M1AnomalyDetector detector = mock(M1AnomalyDetector.class);
        when(detector.detect(NOW, 10, 3, 10, 200)).thenReturn(new DetectionRun(1, 1));
        M1AnomalyScheduler scheduler = new M1AnomalyScheduler(
                detector,
                new M1Properties(null, null, null, null, null, null,
                        new M1Properties.Anomaly(
                                false, Duration.ofMinutes(2), Duration.ofMinutes(10),
                                10, 10, 3, 200)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        scheduler.runSafely();

        verify(detector).detect(NOW, 10, 3, 10, 200);
    }

    @Test
    void runSafelySwallowsFailures() {
        M1AnomalyDetector detector = mock(M1AnomalyDetector.class);
        when(detector.detect(NOW, 10, 3, 10, 200))
                .thenThrow(new IllegalStateException("db down"));
        M1AnomalyScheduler scheduler = new M1AnomalyScheduler(
                detector,
                new M1Properties(null, null, null, null, null, null,
                        new M1Properties.Anomaly(
                                false, Duration.ofMinutes(2), Duration.ofMinutes(10),
                                10, 10, 3, 200)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatCode(scheduler::runSafely).doesNotThrowAnyException();
    }
}
