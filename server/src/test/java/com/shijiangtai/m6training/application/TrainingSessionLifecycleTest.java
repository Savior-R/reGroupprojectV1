package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m6training.domain.port.TrainingClassroomPort;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort.ClassroomSession;
import com.shijiangtai.shared.application.ClockProvider;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TrainingSessionLifecycleTest {

    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingClassroomPort classroomPort;
    @Mock
    private ClockProvider clock;

    @InjectMocks
    private TrainingSessionLifecycle lifecycle;

    @Test
    void returnsFalseWhenSessionIsMissing() {
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.empty());

        assertThat(lifecycle.endAutomatically(SESSION_ID)).isFalse();

        verifyNoInteractions(clock);
    }

    @Test
    void returnsFalseWhenSessionIsNotInProgress() {
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session("ended", NOW.minusSeconds(60))));

        assertThat(lifecycle.endAutomatically(SESSION_ID)).isFalse();

        verifyNoInteractions(clock);
    }

    @Test
    void endsInProgressSessionAndComputesDuration() {
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session("in_progress", NOW.minusSeconds(120))));
        when(clock.now()).thenReturn(NOW);

        assertThat(lifecycle.endAutomatically(SESSION_ID)).isTrue();

        verify(classroomPort).updateStatus(SESSION_ID, "ended", NOW, 120_000L);
    }

    @Test
    void endsWithoutDurationWhenStartedAtIsMissing() {
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session("in_progress", null)));
        when(clock.now()).thenReturn(NOW);

        assertThat(lifecycle.endAutomatically(SESSION_ID)).isTrue();

        verify(classroomPort).updateStatus(SESSION_ID, "ended", NOW, null);
    }

    @Test
    void clampsNegativeDurationToZero() {
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session("in_progress", NOW.plusSeconds(60))));
        when(clock.now()).thenReturn(NOW);

        assertThat(lifecycle.endAutomatically(SESSION_ID)).isTrue();

        verify(classroomPort).updateStatus(SESSION_ID, "ended", NOW, 0L);
    }

    private ClassroomSession session(String status, Instant startedAt) {
        return new ClassroomSession(SESSION_ID, STUDENT_ID, COURSE_ID, status, startedAt, null,
                null, NOW);
    }
}
