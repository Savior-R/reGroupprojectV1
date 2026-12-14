package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FinalScoreInputTest {

    private final Rubric rubric = Rubric.fromSnapshot("free", Map.of());
    private final AiEvaluationSnapshot ai = new AiEvaluationSnapshot(UUID.randomUUID(),
            "completed", new BigDecimal("90.0"), Map.of("content", new BigDecimal("90.0")),
            null, null);

    @Test
    void hasTeacherDimensionsOnlyForDimensionModeWithScores() {
        assertThat(input(teacher(ScoringMode.DIMENSION, Map.of("content",
                new BigDecimal("80.0")))).hasTeacherDimensions()).isTrue();
        assertThat(input(teacher(ScoringMode.DIMENSION, Map.of())).hasTeacherDimensions())
                .isFalse();
        assertThat(input(teacher(ScoringMode.TOTAL, Map.of("content",
                new BigDecimal("80.0")))).hasTeacherDimensions()).isFalse();
        assertThat(input(null).hasTeacherDimensions()).isFalse();
    }

    @Test
    void teacherDimensionsReturnsScoresOrEmptyForMissingTeacher() {
        assertThat(input(teacher(ScoringMode.DIMENSION, Map.of("content",
                new BigDecimal("80.0")))).teacherDimensions())
                .containsEntry("content", new BigDecimal("80.0"));
        assertThat(input(null).teacherDimensions()).isEmpty();
    }

    @Test
    void rejectsMissingRubricOrScoringMode() {
        assertThatThrownBy(() -> new FinalScoreInput(70, 30, ScoringMode.DIMENSION,
                null, ai, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FinalScoreInput(70, 30, null,
                rubric, ai, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void inconsistentFactoryMarksDataError() {
        FinalScoreInput input = FinalScoreInput.inconsistent(70, 30, ScoringMode.DIMENSION,
                rubric, ai, null, "AI 数据缺失");

        assertThat(input.dataErrorCode()).isEqualTo("DATA_INCONSISTENT");
        assertThat(input.dataErrorMessage()).isEqualTo("AI 数据缺失");
    }

    private FinalScoreInput input(TeacherScore teacher) {
        return new FinalScoreInput(70, 30, ScoringMode.DIMENSION, rubric, ai, teacher,
                null, null);
    }

    private TeacherScore teacher(ScoringMode mode, Map<String, BigDecimal> dimensions) {
        return new TeacherScore(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), null, mode, dimensions,
                new BigDecimal("80.0"), null, 1, UUID.randomUUID(),
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-01T00:00:00Z"));
    }
}
