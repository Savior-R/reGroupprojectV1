package com.shijiangtai.m1auth.infrastructure.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m1auth.application.M1RetentionService;
import com.shijiangtai.m1auth.application.M1RetentionService.RetentionRun;
import com.shijiangtai.m1auth.infrastructure.config.M1Properties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class M1RetentionSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-11-30T01:02:03Z");

    @Test
    void propertiesApplySafeDefaults() {
        M1Properties.Retention defaults = new M1Properties.Retention(
                null, null, null, null, null, null);

        assertThat(defaults.enabled()).isTrue();
        assertThat(defaults.initialDelay()).isEqualTo(Duration.ofMinutes(1));
        assertThat(defaults.interval()).isEqualTo(Duration.ofHours(24));
        assertThat(defaults.auditDays()).isEqualTo(180);
        assertThat(defaults.codeDays()).isEqualTo(30);
        assertThat(defaults.batchSize()).isEqualTo(500);
    }

    @Test
    void disabledSchedulerDoesNotStartAndCloseIsIdempotent() throws InterruptedException {
        M1RetentionService service = mock(M1RetentionService.class);
        CountDownLatch called = new CountDownLatch(1);
        when(service.cleanup(any(), any(Integer.class), any(Integer.class), any(Integer.class)))
                .thenAnswer(invocation -> {
                    called.countDown();
                    return new RetentionRun(0, 0, 0);
                });
        M1RetentionScheduler scheduler = new M1RetentionScheduler(
                service,
                new M1Properties(null, null, null, null, null,
                        new M1Properties.Retention(
                                false, Duration.ofMillis(10), Duration.ofMillis(10),
                                180, 30, 500),
                        null),
                Clock.fixed(NOW, ZoneOffset.UTC));

        scheduler.start();

        assertThat(called.await(200, TimeUnit.MILLISECONDS)).isFalse();
        verifyNoInteractions(service);
        assertThatCode(scheduler::close).doesNotThrowAnyException();
        assertThatCode(scheduler::close).doesNotThrowAnyException();
    }

    @Test
    void runSafelyPassesConfiguredParameters() {
        M1RetentionService service = mock(M1RetentionService.class);
        when(service.cleanup(NOW, 180, 30, 500)).thenReturn(new RetentionRun(1, 2, 3));
        M1RetentionScheduler scheduler = new M1RetentionScheduler(
                service,
                new M1Properties(null, null, null, null, null,
                        new M1Properties.Retention(
                                false, Duration.ofMinutes(1), Duration.ofHours(24),
                                180, 30, 500),
                        null),
                Clock.fixed(NOW, ZoneOffset.UTC));

        scheduler.runSafely();

        verify(service).cleanup(NOW, 180, 30, 500);
    }

    @Test
    void runSafelySwallowsFailures() {
        M1RetentionService service = mock(M1RetentionService.class);
        when(service.cleanup(NOW, 180, 30, 500)).thenThrow(new IllegalStateException("db down"));
        M1RetentionScheduler scheduler = new M1RetentionScheduler(
                service,
                new M1Properties(null, null, null, null, null,
                        new M1Properties.Retention(
                                false, Duration.ofMinutes(1), Duration.ofHours(24),
                                180, 30, 500),
                        null),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatCode(scheduler::runSafely).doesNotThrowAnyException();
    }
}
