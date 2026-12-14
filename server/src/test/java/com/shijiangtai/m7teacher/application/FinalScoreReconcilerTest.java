package com.shijiangtai.m7teacher.application;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FinalScoreReconcilerTest {

    @Mock
    private FinalScoreService finalScoreService;
    @Mock
    private UpstreamQueryPort upstream;

    @InjectMocks
    private FinalScoreReconciler reconciler;

    @Test
    void reconcileRecomputesStaleRowsAndContinuesAfterFailure() {
        UUID stale1 = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        UUID failing = UUID.randomUUID();
        UUID stale2 = UUID.randomUUID();
        when(upstream.findRecentSubmissionIds(500))
                .thenReturn(List.of(stale1, fresh, failing, stale2));
        when(finalScoreService.stale(stale1)).thenReturn(true);
        when(finalScoreService.stale(fresh)).thenReturn(false);
        when(finalScoreService.stale(failing)).thenThrow(new RuntimeException("boom"));
        when(finalScoreService.stale(stale2)).thenReturn(true);

        reconciler.reconcile();

        verify(finalScoreService).recompute(stale1);
        verify(finalScoreService).recompute(stale2);
        verify(finalScoreService, never()).recompute(fresh);
        verify(finalScoreService, never()).recompute(failing);
    }
}
