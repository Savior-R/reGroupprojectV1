package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AiEvaluationSnapshotTest {

    @Test
    void reportsStatusBuckets() {
        assertThat(snapshot("completed").completed()).isTrue();
        assertThat(snapshot("partial").partial()).isTrue();
        assertThat(snapshot("failed").failed()).isTrue();
        assertThat(snapshot("pending").pending()).isTrue();
        assertThat(snapshot("running").pending()).isTrue();
        assertThat(snapshot("unknown").completed()).isFalse();
        assertThat(snapshot("unknown").pending()).isFalse();
    }

    @Test
    void missingDimensionsBecomeEmptyMap() {
        AiEvaluationSnapshot snapshot = new AiEvaluationSnapshot(UUID.randomUUID(), "completed",
                new BigDecimal("90.0"), null, null, null);

        assertThat(snapshot.dimensionScores()).isEmpty();
    }

    @Test
    void dimensionsAreImmutableCopy() {
        AiEvaluationSnapshot snapshot = snapshot("completed");

        assertThat(snapshot.dimensionScores()).containsEntry("content", new BigDecimal("90.0"));
        assertThatThrownBy(() -> snapshot.dimensionScores().put("x", BigDecimal.ONE))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private AiEvaluationSnapshot snapshot(String status) {
        return new AiEvaluationSnapshot(UUID.randomUUID(), status, new BigDecimal("90.0"),
                Map.of("content", new BigDecimal("90.0")), null, null);
    }
}
