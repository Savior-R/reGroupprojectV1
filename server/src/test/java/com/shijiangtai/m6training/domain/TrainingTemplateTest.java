package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingTemplateTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID SOURCE_TEMPLATE = UUID.randomUUID();
    private static final UUID SOURCE_PUBLICATION = UUID.randomUUID();
    private static final UUID SOURCE_TASK = UUID.randomUUID();

    @Test
    void createManualStartsActiveWithManualSource() {
        TrainingTemplate template = TrainingTemplate.createManual(ID, TrainingTestData.SCHOOL_ID,
                TrainingTestData.OWNER_ID, TrainingOwnerRole.TEACHER, "  模板  ",
                TrainingLevel.PROGRESSIVE, TrainingTestData.config(), TrainingTestData.NOW);

        assertThat(template.id()).isEqualTo(ID);
        assertThat(template.schoolId()).isEqualTo(TrainingTestData.SCHOOL_ID);
        assertThat(template.ownerAccountId()).isEqualTo(TrainingTestData.OWNER_ID);
        assertThat(template.ownerRole()).isEqualTo(TrainingOwnerRole.TEACHER);
        assertThat(template.name()).isEqualTo("模板");
        assertThat(template.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(template.classroomMode()).isEqualTo(TrainingDefaults.CLASSROOM_MODE);
        assertThat(template.sourceType()).isEqualTo(TrainingTemplateSourceType.MANUAL);
        assertThat(template.status()).isEqualTo(TrainingTemplateStatus.ACTIVE);
        assertThat(template.archivedAt()).isNull();
        assertThat(template.createdAt()).isEqualTo(TrainingTestData.NOW);
        assertThat(template.updatedAt()).isEqualTo(TrainingTestData.NOW);
        assertThat(template.isActive()).isTrue();
        assertThat(template.isOwnedBy(TrainingTestData.OWNER_ID)).isTrue();
        assertThat(template.isOwnedBy(UUID.randomUUID())).isFalse();
    }

    @Test
    void createCopyUsesStudentOwnerAndTemplateSource() {
        TrainingTemplate template = TrainingTemplate.createCopy(ID, TrainingTestData.SCHOOL_ID,
                TrainingTestData.OWNER_ID, "副本", TrainingLevel.MOCK_EXAM,
                TrainingTestData.config(), SOURCE_TEMPLATE, SOURCE_PUBLICATION,
                TrainingTestData.NOW);

        assertThat(template.ownerRole()).isEqualTo(TrainingOwnerRole.STUDENT);
        assertThat(template.sourceType()).isEqualTo(TrainingTemplateSourceType.TEMPLATE);
        assertThat(template.sourceTemplateId()).isEqualTo(SOURCE_TEMPLATE);
        assertThat(template.sourcePublicationId()).isEqualTo(SOURCE_PUBLICATION);
        assertThat(template.trainingLevel()).isEqualTo(TrainingLevel.MOCK_EXAM);
    }

    @Test
    void renameTrimsAndUpdatesTimestamp() {
        TrainingTemplate template = manual();

        template.rename("  新名称  ", TrainingTestData.LATER);

        assertThat(template.name()).isEqualTo("新名称");
        assertThat(template.updatedAt()).isEqualTo(TrainingTestData.LATER);
    }

    @Test
    void renameRejectsBlankOrOversizedName() {
        TrainingTemplate template = manual();

        assertThatThrownBy(() -> template.rename("  ", TrainingTestData.LATER))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> template.rename(
                "a".repeat(TrainingDefaults.MAX_NAME_LENGTH + 1), TrainingTestData.LATER))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
    }

    @Test
    void updateConfigReplacesEditableFields() {
        TrainingTemplate template = manual();
        TrainingConfigSnapshot updated = TrainingConfigSnapshot.of(
                TrainingLevel.MOCK_EXAM, "新课题", "人教版",
                new TrainingDuration(1200, 1200), TrainingDefaults.weights(),
                TrainingDefaults.defaultVirtualStudents(), null);

        template.updateConfig("新名称", TrainingLevel.MOCK_EXAM, updated, TrainingTestData.LATER);

        assertThat(template.name()).isEqualTo("新名称");
        assertThat(template.trainingLevel()).isEqualTo(TrainingLevel.MOCK_EXAM);
        assertThat(template.config()).isSameAs(updated);
        assertThat(template.updatedAt()).isEqualTo(TrainingTestData.LATER);
    }

    @Test
    void archiveIsIdempotent() {
        TrainingTemplate template = manual();

        template.archive(TrainingTestData.LATER);
        Instant firstArchivedAt = template.archivedAt();
        Instant firstUpdatedAt = template.updatedAt();
        template.archive(TrainingTestData.LATER.plusSeconds(60));

        assertThat(template.status()).isEqualTo(TrainingTemplateStatus.ARCHIVED);
        assertThat(template.archivedAt()).isEqualTo(firstArchivedAt);
        assertThat(template.updatedAt()).isEqualTo(firstUpdatedAt);
        assertThat(template.isActive()).isFalse();
    }

    @Test
    void rehydratePreservesTaskSourceAndStatus() {
        TrainingTemplate template = TrainingTemplate.rehydrate(ID, TrainingTestData.SCHOOL_ID,
                TrainingTestData.OWNER_ID, TrainingOwnerRole.TEACHER, "任务模板",
                TrainingLevel.PROGRESSIVE, TrainingTestData.config(),
                TrainingTemplateSourceType.TASK, SOURCE_TASK, 3, null, null,
                TrainingTemplateStatus.ARCHIVED, TrainingTestData.LATER,
                TrainingTestData.NOW, TrainingTestData.LATER);

        assertThat(template.sourceType()).isEqualTo(TrainingTemplateSourceType.TASK);
        assertThat(template.sourceTaskId()).isEqualTo(SOURCE_TASK);
        assertThat(template.sourceTaskConfigVersion()).isEqualTo(3);
        assertThat(template.status()).isEqualTo(TrainingTemplateStatus.ARCHIVED);
        assertThat(template.archivedAt()).isEqualTo(TrainingTestData.LATER);
    }

    private TrainingTemplate manual() {
        return TrainingTemplate.createManual(ID, TrainingTestData.SCHOOL_ID,
                TrainingTestData.OWNER_ID, TrainingOwnerRole.TEACHER, "模板",
                TrainingLevel.PROGRESSIVE, TrainingTestData.config(), TrainingTestData.NOW);
    }
}
