package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TrainingConfigSnapshotTest {

    @Test
    void ofAppliesDefaultsAndForcesMockExamDuration() {
        TrainingConfigSnapshot snapshot = TrainingConfigSnapshot.of(
                TrainingLevel.MOCK_EXAM, "  课题  ", null,
                new TrainingDuration(600, 1200), null, null, null);

        assertThat(snapshot.schemaVersion()).isEqualTo(TrainingDefaults.SCHEMA_VERSION);
        assertThat(snapshot.trainingLevel()).isEqualTo(TrainingLevel.MOCK_EXAM);
        assertThat(snapshot.classroomMode()).isEqualTo(TrainingDefaults.CLASSROOM_MODE);
        assertThat(snapshot.topic()).isEqualTo("课题");
        assertThat(snapshot.duration().recommendedSeconds()).isEqualTo(1200);
        assertThat(snapshot.duration().maxSeconds()).isEqualTo(1200);
        assertThat(snapshot.weights()).containsEntry("content", 30);
        assertThat(snapshot.weights().values().stream().mapToInt(Integer::intValue).sum())
                .isEqualTo(100);
        assertThat(snapshot.virtualStudents()).hasSize(3);
        assertThat(snapshot.levelOr(TrainingLevel.PROGRESSIVE)).isEqualTo(TrainingLevel.MOCK_EXAM);
        assertThat(snapshot.summary()).containsEntry("topic", "课题")
                .containsEntry("duration_seconds", 1200)
                .containsEntry("virtual_student_count", 3)
                .containsEntry("has_reference_material", false);
    }

    @Test
    void ofKeepsProvidedWeightsAndStudents() {
        Map<String, Integer> weights = Map.of("content", 100);
        List<TrainingVirtualStudent> students = List.of(TrainingTestData.student("甲", 1));

        TrainingConfigSnapshot snapshot = TrainingConfigSnapshot.of(
                TrainingLevel.PROGRESSIVE, "课题", "人教版",
                new TrainingDuration(600, 1200), weights, students, null);

        assertThat(snapshot.weights()).containsExactlyEntriesOf(weights);
        assertThat(snapshot.virtualStudents()).containsExactlyElementsOf(students);
        assertThat(snapshot.textbookVersion()).isEqualTo("人教版");
        assertThat(snapshot.levelOr(TrainingLevel.MOCK_EXAM))
                .isEqualTo(TrainingLevel.PROGRESSIVE);
    }

    @Test
    void rejectsInvalidSchemaOrClassroomMode() {
        assertThatThrownBy(() -> snapshot(0, TrainingDefaults.CLASSROOM_MODE, "课题"))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
        assertThatThrownBy(() -> snapshot(2, "other", "课题"))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
    }

    @Test
    void rejectsInvalidTopicAndTextbookVersion() {
        assertThatThrownBy(() -> snapshot(2, TrainingDefaults.CLASSROOM_MODE, "  "))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> snapshot(2, TrainingDefaults.CLASSROOM_MODE,
                "a".repeat(TrainingDefaults.MAX_TOPIC_LENGTH + 1)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> TrainingConfigSnapshot.of(
                TrainingLevel.PROGRESSIVE, "课题",
                "a".repeat(TrainingDefaults.MAX_TEXTBOOK_VERSION_LENGTH + 1),
                new TrainingDuration(600, 1200), TrainingDefaults.weights(),
                TrainingDefaults.defaultVirtualStudents(), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
    }

    @Test
    void rejectsInvalidWeightsAndEmptyStudentGroup() {
        assertThatThrownBy(() -> new TrainingConfigSnapshot(2, TrainingLevel.PROGRESSIVE,
                TrainingDefaults.CLASSROOM_MODE, "课题", null, new TrainingDuration(600, 1200),
                Map.of(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> new TrainingConfigSnapshot(2, TrainingLevel.PROGRESSIVE,
                TrainingDefaults.CLASSROOM_MODE, "课题", null, new TrainingDuration(600, 1200),
                Map.of("content", 99), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> new TrainingConfigSnapshot(2, TrainingLevel.PROGRESSIVE,
                TrainingDefaults.CLASSROOM_MODE, "课题", null, new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), List.of(), null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
    }

    @Test
    void rejectsMissingDuration() {
        assertThatThrownBy(() -> new TrainingConfigSnapshot(2, TrainingLevel.PROGRESSIVE,
                TrainingDefaults.CLASSROOM_MODE, "课题", null, null,
                TrainingDefaults.weights(), List.of(TrainingTestData.student("甲", 1)), null))
                .isInstanceOf(NullPointerException.class);
    }

    private TrainingConfigSnapshot snapshot(int schema, String classroomMode, String topic) {
        return new TrainingConfigSnapshot(schema, TrainingLevel.PROGRESSIVE, classroomMode,
                topic, null, new TrainingDuration(600, 1200), TrainingDefaults.weights(),
                List.of(TrainingTestData.student("甲", 1)), null);
    }
}
