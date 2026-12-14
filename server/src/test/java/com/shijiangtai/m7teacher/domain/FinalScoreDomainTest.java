package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FinalScoreDomainTest {

    private static final UUID SUBMISSION_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void completedFinalScoreRequiresTotalAndCopiesDimensions() {
        LinkedHashMap<String, BigDecimal> dimensions = new LinkedHashMap<>();
        dimensions.put("content", new BigDecimal("88.0"));
        FinalScore score = new FinalScore(SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("90.0"),
                new BigDecimal("80.0"), new BigDecimal("87.0"), dimensions,
                FinalScoreStatus.COMPLETED, UUID.randomUUID(), 2, null, null, NOW);

        assertThat(score.completed()).isTrue();
        assertThat(score.finalTotal()).isEqualByComparingTo("87.0");
        assertThat(score.finalDimensions()).containsEntry("content", new BigDecimal("88.0"));
        assertThatThrownBy(() -> score.finalDimensions().put("x", BigDecimal.ONE))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void completedFinalScoreWithoutTotalIsRejected() {
        assertThatThrownBy(() -> new FinalScore(SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                null, null, null, null, null, Map.of(), FinalScoreStatus.COMPLETED,
                null, 1, null, null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonCompletedFinalScoreMayHaveNoTotals() {
        FinalScore score = new FinalScore(SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                null, null, null, null, null, null, FinalScoreStatus.PENDING_AI,
                null, 1, null, null, NOW);

        assertThat(score.completed()).isFalse();
        assertThat(score.finalDimensions()).isEmpty();
    }

    @Test
    void rejectsMissingRequiredFields() {
        assertThatThrownBy(() -> new FinalScore(null, TASK_ID, COURSE_ID, STUDENT_ID,
                null, null, null, null, null, Map.of(), FinalScoreStatus.PENDING_AI,
                null, 1, null, null, NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FinalScore(SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                null, null, null, null, null, Map.of(), null,
                null, 1, null, null, NOW))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void pendingResultHasNoFinalTotalOrDimensions() {
        FinalScoreResult result = FinalScoreResult.pending(
                FinalScoreStatus.PENDING_TEACHER, new BigDecimal("90.0"), null, null, null);

        assertThat(result.status()).isEqualTo(FinalScoreStatus.PENDING_TEACHER);
        assertThat(result.aiTotal()).isEqualByComparingTo("90.0");
        assertThat(result.teacherTotal()).isNull();
        assertThat(result.finalTotal()).isNull();
        assertThat(result.finalDimensions()).isEmpty();
    }

    @Test
    void resultCopiesDimensions() {
        FinalScoreResult result = new FinalScoreResult(FinalScoreStatus.COMPLETED,
                new BigDecimal("90.0"), new BigDecimal("80.0"), new BigDecimal("87.0"),
                Map.of("content", new BigDecimal("88.0")), null, null);

        assertThat(result.finalDimensions()).containsEntry("content", new BigDecimal("88.0"));
        assertThatThrownBy(() -> result.finalDimensions().put("x", BigDecimal.ONE))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
