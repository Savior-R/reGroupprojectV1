package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TrainingDurationTest {

    @Test
    void exposesMillisAndFixesToMax() {
        TrainingDuration duration = new TrainingDuration(600, 1200);

        assertThat(duration.recommendedMillis()).isEqualTo(600_000);
        assertThat(duration.maxMillis()).isEqualTo(1_200_000);
        assertThat(duration.fixedToMax()).isEqualTo(new TrainingDuration(1200, 1200));
    }

    @Test
    void rejectsOutOfRangeOrInvertedDurations() {
        assertThatThrownBy(() -> new TrainingDuration(0, 100))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
        assertThatThrownBy(() -> new TrainingDuration(100, 3601))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> new TrainingDuration(100, 99))
                .isInstanceOf(TrainingException.class);
    }
}
