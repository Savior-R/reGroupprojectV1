package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GradingConfigTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID UPDATER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(60);

    @Test
    void defaultsUseSeventyThirtyInDimensionMode() {
        GradingConfig config = GradingConfig.defaults(ID, TASK_ID, COURSE_ID, UPDATER, NOW);

        assertThat(config.id()).isEqualTo(ID);
        assertThat(config.taskId()).isEqualTo(TASK_ID);
        assertThat(config.courseId()).isEqualTo(COURSE_ID);
        assertThat(config.aiWeight()).isEqualTo(70);
        assertThat(config.teacherWeight()).isEqualTo(30);
        assertThat(config.scoringMode()).isEqualTo(ScoringMode.DIMENSION);
        assertThat(config.configVersion()).isEqualTo(1);
        assertThat(config.lockedAt()).isNull();
        assertThat(config.locked()).isFalse();
        assertThat(config.updatedBy()).isEqualTo(UPDATER);
        assertThat(config.createdAt()).isEqualTo(NOW);
        assertThat(config.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void updatedIncrementsVersionAndLockCanBeToggled() {
        GradingConfig config = GradingConfig.defaults(ID, TASK_ID, COURSE_ID, UPDATER, NOW);

        GradingConfig updated = config.updated(60, 40, ScoringMode.TOTAL, UPDATER, LATER);
        assertThat(updated.aiWeight()).isEqualTo(60);
        assertThat(updated.teacherWeight()).isEqualTo(40);
        assertThat(updated.scoringMode()).isEqualTo(ScoringMode.TOTAL);
        assertThat(updated.configVersion()).isEqualTo(2);
        assertThat(updated.locked()).isFalse();
        assertThat(updated.updatedAt()).isEqualTo(LATER);

        GradingConfig locked = updated.lockedBy(UPDATER, LATER);
        assertThat(locked.locked()).isTrue();
        assertThat(locked.lockedAt()).isEqualTo(LATER);
        assertThat(locked.configVersion()).isEqualTo(2);

        GradingConfig stillLocked = locked.updated(70, 30, ScoringMode.DIMENSION, UPDATER,
                LATER.plusSeconds(60));
        assertThat(stillLocked.locked()).isTrue();
        assertThat(stillLocked.configVersion()).isEqualTo(3);

        GradingConfig unlocked = stillLocked.unlocked(UPDATER, LATER.plusSeconds(120));
        assertThat(unlocked.locked()).isFalse();
        assertThat(unlocked.lockedAt()).isNull();
        assertThat(unlocked.configVersion()).isEqualTo(3);
    }

    @Test
    void validateAcceptsOnlyZeroToHundredWeightsSummingToHundredAndKnownMode() {
        GradingConfig.validate(70, 30, ScoringMode.DIMENSION);
        GradingConfig.validate(0, 100, ScoringMode.TOTAL);
        GradingConfig.validate(100, 0, ScoringMode.TOTAL);

        for (int[] weights : new int[][] {{-1, 101}, {101, -1}, {70, 40}, {0, 0}}) {
            assertThatThrownBy(() -> GradingConfig.validate(
                    weights[0], weights[1], ScoringMode.DIMENSION))
                    .isInstanceOf(M7Exception.class)
                    .extracting(exception -> ((M7Exception) exception).code())
                    .isEqualTo(M7ErrorCode.GRADING_CONFIG_INVALID);
        }
        assertThatThrownBy(() -> GradingConfig.validate(70, 30, null))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_INVALID);
    }

    @Test
    void rejectsMissingRequiredFields() {
        assertThatThrownBy(() -> new GradingConfig(null, TASK_ID, COURSE_ID, 70, 30,
                ScoringMode.DIMENSION, 1, null, UPDATER, NOW, NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new GradingConfig(ID, TASK_ID, COURSE_ID, 70, 30,
                null, 1, null, UPDATER, NOW, NOW))
                .isInstanceOf(NullPointerException.class);
    }
}
