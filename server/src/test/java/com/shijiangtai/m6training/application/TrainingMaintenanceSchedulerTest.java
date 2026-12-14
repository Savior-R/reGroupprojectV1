package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m6training.domain.TrainingSessionMetaRepository;
import com.shijiangtai.m6training.domain.TrainingSessionMetaRepository.TrainingSessionDeadline;
import com.shijiangtai.shared.application.ClockProvider;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class TrainingMaintenanceSchedulerTest {

    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingCleanupService cleanupService;
    @Mock
    private TrainingTemplateReconciler templateReconciler;
    @Mock
    private TrainingSessionLifecycle sessionLifecycle;
    @Mock
    private TrainingSessionMetaRepository sessionMetaRepository;
    @Mock
    private ClockProvider clock;

    @InjectMocks
    private TrainingMaintenanceScheduler scheduler;

    @Test
    void endExpiredSessionsEndsEachDeadline() {
        when(clock.now()).thenReturn(NOW);
        when(sessionMetaRepository.listInProgressPastDeadline(NOW, 100))
                .thenReturn(List.of(new TrainingSessionDeadline(SESSION_ID,
                        NOW.minusSeconds(60), 1200)));

        ReflectionTestUtils.invokeMethod(scheduler, "endExpiredSessions");

        verify(sessionLifecycle).endAutomatically(SESSION_ID);
    }

    @Test
    void reconcileTemplatesDelegatesToReconciler() {
        ReflectionTestUtils.invokeMethod(scheduler, "reconcileTemplates");

        verify(templateReconciler).reconcile();
    }

    @Test
    void cleanupRunsAllCleanupTasks() {
        ReflectionTestUtils.invokeMethod(scheduler, "cleanup");

        verify(cleanupService).expireDueRecords();
        verify(cleanupService).cleanupPendingRecords();
        verify(cleanupService).expireUnusedMaterials();
    }

    @Test
    void maintenanceTasksSwallowRuntimeFailures() {
        when(clock.now()).thenReturn(NOW);
        when(sessionMetaRepository.listInProgressPastDeadline(NOW, 100))
                .thenThrow(new RuntimeException("db unavailable"));
        doThrow(new RuntimeException("db unavailable"))
                .when(cleanupService).expireDueRecords();

        assertThatCode(() -> ReflectionTestUtils.invokeMethod(scheduler, "endExpiredSessions"))
                .doesNotThrowAnyException();
        assertThatCode(() -> ReflectionTestUtils.invokeMethod(scheduler, "cleanup"))
                .doesNotThrowAnyException();
    }

    @Test
    void startsAndStopsSchedulerThread() {
        scheduler.start();

        assertThatCode(scheduler::stop).doesNotThrowAnyException();
    }
}
