package com.shijiangtai.m6training.infrastructure.crossmodule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shijiangtai.m3classroom.application.port.TrainingTemplateQueryPort.TaskTemplateConfig;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingDuration;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingReferenceMaterial;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateSourceType;
import com.shijiangtai.m6training.domain.TrainingTemplateStatus;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort;
import com.shijiangtai.m6training.domain.port.TrainingMaterialObjectReader;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TrainingTemplateQueryAdapterTest {

    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final String OBJECT_KEY = "template-materials/material-1.txt";

    private TrainingTemplateRepository templateRepository;
    private CourseDirectoryPort courseDirectoryPort;
    private TrainingMaterialObjectReader materialObjectReader;
    private TrainingTemplateQueryAdapter adapter;

    @BeforeEach
    void setUp() {
        templateRepository = mock(TrainingTemplateRepository.class);
        courseDirectoryPort = mock(CourseDirectoryPort.class);
        materialObjectReader = mock(TrainingMaterialObjectReader.class);
        adapter = new TrainingTemplateQueryAdapter(
                templateRepository, courseDirectoryPort, materialObjectReader);
    }

    @Test
    void returnsTemplateConfigAndMaterialBytesForOwner() {
        byte[] bytes = "材料内容".getBytes(StandardCharsets.UTF_8);
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template()));
        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseDirectoryPort.CourseInfo(
                        COURSE_ID, SCHOOL_ID, "课程", true, null)));
        when(materialObjectReader.read(OBJECT_KEY)).thenReturn(Optional.of(bytes));

        Optional<TaskTemplateConfig> result = adapter.findTaskConfig(
                new AccountId(TEACHER_ID), new CourseId(COURSE_ID), TEMPLATE_ID);

        assertThat(result).isPresent();
        TaskTemplateConfig config = result.orElseThrow();
        assertThat(config.topic()).isEqualTo("模板课题");
        assertThat(config.textbookVersion()).isEqualTo("模板教材");
        assertThat(config.durationRecommendedSeconds()).isEqualTo(600);
        assertThat(config.durationMaxSeconds()).isEqualTo(900);
        assertThat(config.virtualStudents()).isNotEmpty();
        assertThat(config.referenceMaterial()).isNotNull();
        assertThat(config.referenceMaterial().content()).isEqualTo(bytes);
    }

    @Test
    void returnsEmptyWhenTemplateIsNotOwnedByTeacher() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.empty());

        assertThat(adapter.findTaskConfig(
                new AccountId(TEACHER_ID), new CourseId(COURSE_ID), TEMPLATE_ID)).isEmpty();
    }

    @Test
    void failsWithMaterialCopyCodeWhenObjectIsMissing() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template()));
        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseDirectoryPort.CourseInfo(
                        COURSE_ID, SCHOOL_ID, "课程", true, null)));
        when(materialObjectReader.read(OBJECT_KEY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adapter.findTaskConfig(
                new AccountId(TEACHER_ID), new CourseId(COURSE_ID), TEMPLATE_ID))
                .isInstanceOfSatisfying(DomainException.class,
                        exception -> assertThat(exception.code())
                                .isEqualTo(ErrorCode.TASK_TEMPLATE_MATERIAL_COPY_FAILED));
    }

    private static TrainingTemplate template() {
        TrainingReferenceMaterial material = new TrainingReferenceMaterial(
                "材料.txt", OBJECT_KEY, "text/plain", 12, "材料内容", 4);
        TrainingConfigSnapshot config = TrainingConfigSnapshot.of(
                TrainingLevel.PROGRESSIVE,
                "模板课题",
                "模板教材",
                new TrainingDuration(600, 900),
                null,
                null,
                material);
        Instant now = Instant.parse("2026-11-29T00:00:00Z");
        return TrainingTemplate.rehydrate(
                TEMPLATE_ID,
                SCHOOL_ID,
                TEACHER_ID,
                TrainingOwnerRole.TEACHER,
                "模板",
                TrainingLevel.PROGRESSIVE,
                config,
                TrainingTemplateSourceType.MANUAL,
                null,
                null,
                null,
                null,
                TrainingTemplateStatus.ACTIVE,
                null,
                now,
                now);
    }
}
