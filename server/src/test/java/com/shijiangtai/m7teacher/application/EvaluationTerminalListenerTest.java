package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.shijiangtai.m7teacher.domain.EvaluationTerminalEvent;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EvaluationTerminalListenerTest {

    @Mock
    private FinalScoreService finalScoreService;

    @InjectMocks
    private EvaluationTerminalListener listener;

    @Test
    void ignoresNullNonTaskAndSourcelessEvents() {
        listener.onTerminal(null);
        listener.onTerminal(event("training", UUID.randomUUID()));
        listener.onTerminal(event("task_submission", null));

        verifyNoInteractions(finalScoreService);
    }

    @Test
    void recomputesTaskSubmissionAndSwallowsFailures() {
        UUID submissionId = UUID.randomUUID();

        listener.onTerminal(event("task_submission", submissionId));
        verify(finalScoreService).recompute(submissionId);

        UUID failingSubmission = UUID.randomUUID();
        doThrow(new RuntimeException("boom")).when(finalScoreService).recompute(failingSubmission);
        assertThatCode(() -> listener.onTerminal(
                event("task_submission", failingSubmission))).doesNotThrowAnyException();
    }

    private EvaluationTerminalEvent event(String sourceType, UUID sourceId) {
        return new EvaluationTerminalEvent(UUID.randomUUID(), sourceType, sourceId,
                "completed", Instant.parse("2026-01-01T00:00:00Z"), 1);
    }
}
