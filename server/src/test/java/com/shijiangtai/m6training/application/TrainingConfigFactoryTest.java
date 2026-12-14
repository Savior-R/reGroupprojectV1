package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m6training.application.command.VirtualStudentCommand;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingDefaults;
import com.shijiangtai.m6training.domain.TrainingDuration;
import com.shijiangtai.m6training.domain.TrainingEffectiveConfig;
import com.shijiangtai.m6training.domain.TrainingError;
import com.shijiangtai.m6training.domain.TrainingException;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingMaterial;
import com.shijiangtai.m6training.domain.TrainingMaterialUsage;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingReferenceMaterial;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingVirtualStudent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingConfigFactoryTest {

    private final TrainingConfigFactory factory = new TrainingConfigFactory();

    @Test
    void snapshotAppliesDefaultsForOmittedFields() {
        TrainingConfigSnapshot snapshot = factory.snapshot(
                TrainingLevel.PROGRESSIVE, "  课题  ", null, null, null, null, null, null);

        assertThat(snapshot.schemaVersion()).isEqualTo(TrainingDefaults.SCHEMA_VERSION);
        assertThat(snapshot.topic()).isEqualTo("课题");
        assertThat(snapshot.duration()).isEqualTo(new TrainingDuration(900, 1200));
        assertThat(snapshot.weights()).containsEntry("content", 30);
        assertThat(snapshot.virtualStudents()).hasSize(3);
        assertThat(snapshot.referenceMaterial()).isNull();
    }

    @Test
    void snapshotForMockExamFixesDurationToMax() {
        TrainingConfigSnapshot snapshot = factory.snapshot(
                TrainingLevel.MOCK_EXAM, "课题", null, 600, 1200, null, null, null);

        assertThat(snapshot.duration()).isEqualTo(new TrainingDuration(1200, 1200));
    }

    @Test
    void snapshotRejectsMissingLevelOrBlankTopic() {
        assertThatThrownBy(() -> factory.snapshot(null, "课题", null, null, null, null, null, null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> factory.snapshot(
                TrainingLevel.PROGRESSIVE, "  ", null, null, null, null, null, null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
    }

    @Test
    void snapshotValidatesWeights() {
        assertThatThrownBy(() -> factory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, Map.of("unknown", 100), null, null))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> factory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, Map.of("content", 101), null, null))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> factory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, Map.of("content", 100), null, null))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> factory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, Map.of("content", 30, "expression", 20, "interaction", 20,
                        "board", 15, "time", 14), null, null))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void forTemplateUsesConfigAndReplacesStudents() {
        TrainingConfigSnapshot config = factory.snapshot(
                TrainingLevel.PROGRESSIVE, "课题", null, null, null, null, null, null);
        TrainingTemplate template = TrainingTemplate.createManual(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), TrainingOwnerRole.TEACHER, "模板",
                TrainingLevel.PROGRESSIVE, config, Instant.parse("2026-01-01T00:00:00Z"));
        UUID courseId = UUID.randomUUID();
        UUID publicationId = UUID.randomUUID();

        TrainingEffectiveConfig inherited = factory.forTemplate(
                template, courseId, publicationId, null);
        List<TrainingVirtualStudent> replacement = List.of(
                factory.toDomain(List.of(command("甲", 1))).getFirst());
        TrainingEffectiveConfig overridden = factory.forTemplate(
                template, courseId, publicationId, replacement);

        assertThat(inherited.templateId()).isEqualTo(template.id());
        assertThat(inherited.publicationId()).isEqualTo(publicationId);
        assertThat(inherited.courseId()).isEqualTo(courseId);
        assertThat(inherited.virtualStudents()).containsExactlyElementsOf(config.virtualStudents());
        assertThat(overridden.virtualStudents()).containsExactlyElementsOf(replacement);
    }

    @Test
    void freeUsesDefaultsForBlankTopicAndEmptyStudents() {
        UUID courseId = UUID.randomUUID();

        TrainingEffectiveConfig config = factory.free(
                TrainingLevel.PROGRESSIVE, courseId, null, null, null);

        assertThat(config.templateId()).isNull();
        assertThat(config.publicationId()).isNull();
        assertThat(config.courseId()).isEqualTo(courseId);
        assertThat(config.topic()).isEqualTo(TrainingDefaults.DEFAULT_TOPIC);
        assertThat(config.duration()).isEqualTo(new TrainingDuration(900, 1200));
        assertThat(config.weights()).containsEntry("content", 30);
        assertThat(config.virtualStudents()).hasSize(3);
    }

    @Test
    void freeRejectsTooLongTopic() {
        assertThatThrownBy(() -> factory.free(TrainingLevel.PROGRESSIVE, UUID.randomUUID(),
                "a".repeat(TrainingDefaults.MAX_TOPIC_LENGTH + 1), null, null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
    }

    @Test
    void toDomainMapsCommandsAndDefaultsSeatAndSort() {
        assertThat(factory.toDomain(null)).isEmpty();

        List<TrainingVirtualStudent> students = factory.toDomain(List.of(
                command("甲", null), command("乙", 7)));

        assertThat(students).hasSize(2);
        assertThat(students.get(0).seatNo()).isEqualTo(1);
        assertThat(students.get(0).sortOrder()).isEqualTo(1);
        assertThat(students.get(1).seatNo()).isEqualTo(7);
        assertThat(students.get(1).sortOrder()).isEqualTo(7);
    }

    @Test
    void toReferenceMapsMaterialFields() {
        TrainingMaterial material = TrainingMaterial.create(UUID.randomUUID(), UUID.randomUUID(),
                TrainingMaterialUsage.TEMPLATE, "handout.pdf", "application/pdf", 100,
                "training-materials/handout.pdf", "正文", Instant.parse("2026-01-01T00:00:00Z"),
                null);

        TrainingReferenceMaterial reference = factory.toReference(material);

        assertThat(reference.filename()).isEqualTo("handout.pdf");
        assertThat(reference.objectKey()).isEqualTo("training-materials/handout.pdf");
        assertThat(reference.mime()).isEqualTo("application/pdf");
        assertThat(reference.size()).isEqualTo(100);
        assertThat(reference.parsedText()).isEqualTo("正文");
        assertThat(reference.charCount()).isEqualTo(2);
        assertThat(factory.toReference(null)).isNull();
    }

    @Test
    void durationUsesDefaultsAndForcesMockExamToMax() {
        assertThat(factory.duration(TrainingLevel.PROGRESSIVE, null, null))
                .isEqualTo(new TrainingDuration(900, 1200));
        assertThat(factory.duration(TrainingLevel.MOCK_EXAM, null, null))
                .isEqualTo(new TrainingDuration(1200, 1200));
        assertThat(factory.duration(TrainingLevel.PROGRESSIVE, 600, 1800))
                .isEqualTo(new TrainingDuration(600, 1800));
    }

    private VirtualStudentCommand command(String name, Integer seat) {
        BigDecimal half = new BigDecimal("0.50");
        return new VirtualStudentCommand(name, "avatar", "", half, half, half, half, half,
                seat, seat);
    }
}
