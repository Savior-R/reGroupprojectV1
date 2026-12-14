package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.shijiangtai.m6training.application.event.TrainingRecordCleanupRequestedEvent;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TrainingRecordCleanupListenerTest {

    @Mock
    private TrainingRecordCleanupExecutor cleanupExecutor;

    @InjectMocks
    private TrainingRecordCleanupListener listener;

    @Test
    void delegatesCleanupRequest() {
        UUID recordId = UUID.randomUUID();

        listener.onCleanupRequested(new TrainingRecordCleanupRequestedEvent(recordId));

        verify(cleanupExecutor).cleanupRecord(recordId);
    }

    @Test
    void swallowsCleanupFailureForScheduledRetry() {
        UUID recordId = UUID.randomUUID();
        doThrow(new RuntimeException("minio unavailable"))
                .when(cleanupExecutor).cleanupRecord(recordId);

        assertThatCode(() -> listener.onCleanupRequested(
                new TrainingRecordCleanupRequestedEvent(recordId)))
                .doesNotThrowAnyException();
    }
}
