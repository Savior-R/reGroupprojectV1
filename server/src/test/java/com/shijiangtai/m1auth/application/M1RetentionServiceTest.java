package com.shijiangtai.m1auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m1auth.application.M1RetentionService.RetentionRun;
import com.shijiangtai.m1auth.domain.M1OpsRepository;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class M1RetentionServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T10:35:00Z");

    @Test
    void cleanupLoopsUntilBatchIsNotFull() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.deleteExpiredUnusedCodes(any(), eq(2))).thenReturn(2, 2, 1);
        when(repository.deleteConsumedCodesBefore(any(), eq(2))).thenReturn(0);
        when(repository.deleteAuditEventsBefore(any(), eq(2))).thenReturn(0);

        RetentionRun run = new M1RetentionService(repository).cleanup(NOW, 180, 30, 2);

        assertThat(run.expiredCodes()).isEqualTo(5);
        assertThat(run.consumedCodes()).isZero();
        assertThat(run.auditEvents()).isZero();
        verify(repository, times(3)).deleteExpiredUnusedCodes(any(), eq(2));
    }

    @Test
    void cutoffsAreDerivedFromConfiguredDays() {
        M1OpsRepository repository = mock(M1OpsRepository.class);
        when(repository.deleteExpiredUnusedCodes(any(), eq(500))).thenReturn(0);
        when(repository.deleteConsumedCodesBefore(any(), eq(500))).thenReturn(0);
        when(repository.deleteAuditEventsBefore(any(), eq(500))).thenReturn(0);

        new M1RetentionService(repository).cleanup(NOW, 180, 30, 500);

        ArgumentCaptor<Instant> codeCutoff = ArgumentCaptor.forClass(Instant.class);
        verify(repository).deleteConsumedCodesBefore(codeCutoff.capture(), eq(500));
        assertThat(codeCutoff.getValue()).isEqualTo(NOW.minus(Duration.ofDays(30)));

        ArgumentCaptor<Instant> auditCutoff = ArgumentCaptor.forClass(Instant.class);
        verify(repository).deleteAuditEventsBefore(auditCutoff.capture(), eq(500));
        assertThat(auditCutoff.getValue()).isEqualTo(NOW.minus(Duration.ofDays(180)));

        verify(repository).deleteExpiredUnusedCodes(NOW, 500);
    }

    @Test
    void rejectsNonPositiveConfiguration() {
        M1RetentionService service = new M1RetentionService(mock(M1OpsRepository.class));

        assertThatThrownBy(() -> service.cleanup(NOW, 0, 30, 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.cleanup(NOW, 180, 0, 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.cleanup(NOW, 180, 30, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
