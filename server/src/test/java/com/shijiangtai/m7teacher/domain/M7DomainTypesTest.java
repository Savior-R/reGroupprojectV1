package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class M7DomainTypesTest {

    @Test
    void scoringModeRoundTripsCaseInsensitively() {
        assertThat(ScoringMode.fromWire("dimension")).isEqualTo(ScoringMode.DIMENSION);
        assertThat(ScoringMode.fromWire("TOTAL")).isEqualTo(ScoringMode.TOTAL);
        assertThat(ScoringMode.DIMENSION.wireValue()).isEqualTo("dimension");
        assertThatThrownBy(() -> ScoringMode.fromWire("unknown"))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_INVALID);
        assertThatThrownBy(() -> ScoringMode.fromWire(null))
                .isInstanceOf(M7Exception.class);
    }

    @Test
    void finalScoreStatusRoundTrips() {
        for (FinalScoreStatus status : FinalScoreStatus.values()) {
            assertThat(FinalScoreStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        assertThatThrownBy(() -> FinalScoreStatus.fromWire("unknown"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void taskModeViewExposesDimensionsAndDefaultWeights() {
        assertThat(TaskModeView.FREE.dimensions()).hasSize(5);
        assertThat(TaskModeView.SCENARIO.dimensions()).hasSize(5);
        assertThat(TaskModeView.INTERVIEW.dimensions())
                .containsExactly("content", "expression", "time");
        assertThat(TaskModeView.FREE.defaultWeights().values().stream()
                .mapToInt(Integer::intValue).sum()).isEqualTo(100);
        assertThat(TaskModeView.INTERVIEW.defaultWeights())
                .containsEntry("content", 40)
                .containsEntry("expression", 30)
                .containsEntry("time", 30);
        assertThat(TaskModeView.fromWire("interview")).isEqualTo(TaskModeView.INTERVIEW);
        assertThatThrownBy(() -> TaskModeView.fromWire("unknown"))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.DATA_INCONSISTENT);
    }

    @Test
    void terminalEventIdentifiesTaskSubmissions() {
        EvaluationTerminalEvent event = new EvaluationTerminalEvent(UUID.randomUUID(),
                "task_submission", UUID.randomUUID(), "completed", Instant.now(), 1);

        assertThat(event.taskSubmission()).isTrue();
        assertThat(new EvaluationTerminalEvent(UUID.randomUUID(), "training", UUID.randomUUID(),
                "completed", Instant.now(), 1).taskSubmission()).isFalse();
    }

    @Test
    void errorCodesExposeHttpStatusAndExceptionDetails() {
        assertThat(M7ErrorCode.VALIDATION_ERROR.httpStatus()).isEqualTo(400);
        assertThat(M7ErrorCode.GRADING_CONFIG_INVALID.httpStatus()).isEqualTo(422);
        assertThat(M7ErrorCode.GRADING_CONFIG_LOCKED.httpStatus()).isEqualTo(409);
        assertThat(M7ErrorCode.RESOURCE_NOT_FOUND.httpStatus()).isEqualTo(404);
        assertThat(M7ErrorCode.INTERNAL_ERROR.httpStatus()).isEqualTo(500);

        M7Exception exception = new M7Exception(M7ErrorCode.DATA_INCONSISTENT, "bad",
                java.util.Map.of("field", "score"));
        assertThat(exception.code()).isEqualTo(M7ErrorCode.DATA_INCONSISTENT);
        assertThat(exception.details()).containsEntry("field", "score");
        assertThat(new M7Exception(M7ErrorCode.INTERNAL_ERROR, "boom").details()).isEmpty();
    }
}
