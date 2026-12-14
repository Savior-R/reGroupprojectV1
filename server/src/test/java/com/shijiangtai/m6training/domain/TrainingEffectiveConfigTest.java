package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingEffectiveConfigTest {

    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID PUBLICATION_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();

    @Test
    void keepsSessionSnapshotFields() {
        TrainingEffectiveConfig config = config();

        assertThat(config.schemaVersion()).isEqualTo(2);
        assertThat(config.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(config.publicationId()).isEqualTo(PUBLICATION_ID);
        assertThat(config.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(config.courseId()).isEqualTo(COURSE_ID);
        assertThat(config.topic()).isEqualTo("课题");
        assertThat(config.duration()).isEqualTo(new TrainingDuration(600, 1200));
        assertThat(config.weights()).containsEntry("content", 30);
        assertThat(config.virtualStudents()).hasSize(1);
    }

    @Test
    void rejectsInvalidSchemaOrMissingLevel() {
        assertThatThrownBy(() -> new TrainingEffectiveConfig(0, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
        assertThatThrownBy(() -> new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                null, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsInvalidTopicWeightsOrStudentGroup() {
        assertThatThrownBy(() -> new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "  ", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_CONFIG_INVALID);
        assertThatThrownBy(() -> new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                Map.of("content", 99), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
        assertThatThrownBy(() -> new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
    }

    @Test
    void rejectsPublicationWithoutTemplate() {
        assertThatThrownBy(() -> new TrainingEffectiveConfig(2, null, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
    }

    @Test
    void rejectsMissingDuration() {
        assertThatThrownBy(() -> new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", null,
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(NullPointerException.class);
    }

    private TrainingEffectiveConfig config() {
        return new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null);
    }
}
