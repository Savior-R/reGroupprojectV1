package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m3classroom.application.port.MaterialObjectStorage;
import com.shijiangtai.m6training.application.command.CopyTrainingTemplateCommand;
import com.shijiangtai.m6training.application.command.CreateTrainingTemplateCommand;
import com.shijiangtai.m6training.application.command.UpdateTrainingTemplateCommand;
import com.shijiangtai.m6training.application.view.TaskTemplateConfigView;
import com.shijiangtai.m6training.application.view.TrainingTemplateDetailView;
import com.shijiangtai.m6training.application.view.TrainingTemplateSummaryView;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingError;
import com.shijiangtai.m6training.domain.TrainingException;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingMaterial;
import com.shijiangtai.m6training.domain.TrainingMaterialRepository;
import com.shijiangtai.m6training.domain.TrainingMaterialStatus;
import com.shijiangtai.m6training.domain.TrainingMaterialUsage;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingReferenceMaterial;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplatePublication;
import com.shijiangtai.m6training.domain.TrainingTemplatePublicationRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateStatus;
import com.shijiangtai.m6training.domain.TrainingUnpublishReason;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort.CourseInfo;
import com.shijiangtai.m6training.domain.port.SourceTaskPort;
import com.shijiangtai.m6training.domain.port.TrainingMaterialObjectReader;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.PageResult;
import com.shijiangtai.shared.domain.SchoolId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class TrainingTemplateServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID COPY_ID = UUID.randomUUID();
    private static final UUID PUBLICATION_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID MATERIAL_ID = UUID.randomUUID();
    private static final UUID NEW_MATERIAL_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingTemplateRepository templateRepository;
    @Mock
    private TrainingTemplatePublicationRepository publicationRepository;
    @Mock
    private TrainingMaterialRepository materialRepository;
    @Mock
    private TrainingTemplateLifecycle lifecycle;
    @Mock
    private CourseDirectoryPort courseDirectoryPort;
    @Mock
    private MaterialObjectStorage materialStorage;
    @Mock
    private TrainingMaterialObjectReader materialObjectReader;
    @Mock
    private SourceTaskPort sourceTaskPort;
    @Mock
    private M6Access access;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clock;

    private final TrainingConfigFactory configFactory = new TrainingConfigFactory();
    private TrainingTemplateServiceImpl service;

    private final CurrentUser teacher = user(TEACHER_ID, AccountType.TEACHER);
    private final CurrentUser student = user(STUDENT_ID, AccountType.STUDENT);
    private final CurrentUser admin = user(UUID.randomUUID(), AccountType.ADMIN);

    @BeforeEach
    void setUp() {
        service = new TrainingTemplateServiceImpl(templateRepository, publicationRepository,
                materialRepository, lifecycle, configFactory, courseDirectoryPort,
                materialStorage, materialObjectReader, sourceTaskPort, access, idGenerator,
                clock);
    }

    @Test
    void createBuildsManualTeacherTemplate() {
        when(clock.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(TEMPLATE_ID);
        when(templateRepository.countActiveByOwner(TEACHER_ID)).thenReturn(0L);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.create(teacher, createCommand(null));

        assertThat(view.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.ownerRole()).isEqualTo(TrainingOwnerRole.TEACHER);
        assertThat(view.name()).isEqualTo("模板");
        assertThat(view.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(view.topic()).isEqualTo("课题");
        assertThat(view.status()).isEqualTo("active");
        assertThat(view.publishedCourseCount()).isZero();
        assertThat(view.configLocked()).isFalse();
        assertThat(view.referenceMaterial()).isNull();
        verify(templateRepository).lockOwner(TEACHER_ID);
        verify(templateRepository).save(any(TrainingTemplate.class));
    }

    @Test
    void createRejectsAdminAndRoleMismatch() {
        assertThatThrownBy(() -> service.create(admin, createCommand(null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.ROLE_NOT_ALLOWED);

        CreateTrainingTemplateCommand mismatched = new CreateTrainingTemplateCommand(
                "student", "模板", "progressive", "课题", null, null, null, null, null, null);
        assertThatThrownBy(() -> service.create(teacher, mismatched))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
    }

    @Test
    void createRejectsMissingLevel() {
        CreateTrainingTemplateCommand command = new CreateTrainingTemplateCommand(
                null, "模板", null, "课题", null, null, null, null, null, null);

        assertThatThrownBy(() -> service.create(teacher, command))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
    }

    @Test
    void createRejectsQuotaExceeded() {
        when(clock.now()).thenReturn(NOW);
        when(templateRepository.countActiveByOwner(TEACHER_ID)).thenReturn(30L);

        assertThatThrownBy(() -> service.create(teacher, createCommand(null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_LIMIT);

        verify(templateRepository, never()).save(any());
    }

    @Test
    void createAttachesUploadedTemplateMaterial() {
        TrainingMaterial material = material(MATERIAL_ID, TEACHER_ID,
                TrainingMaterialUsage.TEMPLATE, TrainingMaterialStatus.UPLOADED);
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, TEACHER_ID))
                .thenReturn(Optional.of(material));
        when(clock.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(TEMPLATE_ID);
        when(templateRepository.countActiveByOwner(TEACHER_ID)).thenReturn(0L);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(materialRepository.save(any(TrainingMaterial.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.create(teacher, createCommand(MATERIAL_ID));

        assertThat(view.referenceMaterial()).isNotNull();
        assertThat(view.referenceMaterial().filename()).isEqualTo("handout.pdf");
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.ATTACHED);
        assertThat(material.templateId()).isEqualTo(TEMPLATE_ID);
        verify(materialRepository).save(material);
    }

    @Test
    void createRejectsMissingOrUnusableMaterial() {
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, TEACHER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(teacher, createCommand(MATERIAL_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);

        TrainingMaterial used = material(MATERIAL_ID, TEACHER_ID,
                TrainingMaterialUsage.TEMPLATE, TrainingMaterialStatus.USED);
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, TEACHER_ID))
                .thenReturn(Optional.of(used));
        assertThatThrownBy(() -> service.create(teacher, createCommand(MATERIAL_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);
    }

    @Test
    void copyCreatesStudentCopyWithDefaultName() {
        TrainingTemplate source = template(TEMPLATE_ID, TEACHER_ID, TrainingOwnerRole.TEACHER,
                TrainingTemplateStatus.ACTIVE, config(), "源模板");
        stubCopyContext(source);
        when(templateRepository.countActiveByOwner(STUDENT_ID)).thenReturn(0L);
        when(idGenerator.nextId()).thenReturn(COPY_ID);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null));

        assertThat(view.templateId()).isEqualTo(COPY_ID);
        assertThat(view.ownerRole()).isEqualTo(TrainingOwnerRole.STUDENT);
        assertThat(view.sourceType().wireValue()).isEqualTo("template");
        assertThat(view.sourceTemplateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.sourcePublicationId()).isEqualTo(PUBLICATION_ID);
        assertThat(view.name()).isEqualTo("源模板（副本）");
        verify(access).requireStudent(student);
        verify(templateRepository).lockOwner(STUDENT_ID);
    }

    @Test
    void copyCopiesReferenceMaterialToStudentObject() {
        TrainingReferenceMaterial reference = new TrainingReferenceMaterial(
                "handout.pdf", "src/handout.pdf", "application/pdf", 4, "text", 4);
        TrainingConfigSnapshot sourceConfig = configFactory.snapshot(
                TrainingLevel.PROGRESSIVE, "课题", null, null, null, null, null, reference);
        TrainingTemplate source = template(TEMPLATE_ID, TEACHER_ID, TrainingOwnerRole.TEACHER,
                TrainingTemplateStatus.ACTIVE, sourceConfig, "源模板");
        stubCopyContext(source);
        when(templateRepository.countActiveByOwner(STUDENT_ID)).thenReturn(0L);
        byte[] bytes = "text".getBytes(StandardCharsets.UTF_8);
        when(materialObjectReader.read("src/handout.pdf")).thenReturn(Optional.of(bytes));
        when(idGenerator.nextId()).thenReturn(MATERIAL_ID, COPY_ID);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(materialRepository.save(any(TrainingMaterial.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, "自定义副本"));

        assertThat(view.name()).isEqualTo("自定义副本");
        assertThat(view.referenceMaterial()).isNotNull();
        assertThat(view.referenceMaterial().filename()).isEqualTo("handout.pdf");
        assertThat(view.referenceMaterial().size()).isEqualTo(4);
        verify(materialStorage).put(anyString(), eq(bytes), eq("application/pdf"));
        verify(materialRepository).save(any(TrainingMaterial.class));
    }

    @Test
    void copyFailsWhenMaterialBytesAreMissingOrUploadFails() {
        TrainingReferenceMaterial reference = new TrainingReferenceMaterial(
                "handout.pdf", "src/handout.pdf", "application/pdf", 4, "text", 4);
        TrainingConfigSnapshot sourceConfig = configFactory.snapshot(
                TrainingLevel.PROGRESSIVE, "课题", null, null, null, null, null, reference);
        TrainingTemplate source = template(TEMPLATE_ID, TEACHER_ID, TrainingOwnerRole.TEACHER,
                TrainingTemplateStatus.ACTIVE, sourceConfig, "源模板");
        stubCopyContext(source);
        when(templateRepository.countActiveByOwner(STUDENT_ID)).thenReturn(0L);
        when(materialObjectReader.read("src/handout.pdf")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_COPY_FAILED);
    }

    @Test
    void copyRejectsInvalidPublicationOrSource() {
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_NOT_FOUND);

        TrainingTemplatePublication unpublished = TrainingTemplatePublication.publish(
                PUBLICATION_ID, TEMPLATE_ID, COURSE_ID, TEACHER_ID, NOW);
        unpublished.unpublish(TrainingUnpublishReason.MANUAL, NOW);
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(unpublished));
        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_UNAVAILABLE);

        TrainingTemplatePublication published = publication();
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.of(published));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_UNAVAILABLE);
    }

    @Test
    void copyRejectsIneligibleCourseAndQuota() {
        TrainingTemplate source = template(TEMPLATE_ID, TEACHER_ID, TrainingOwnerRole.TEACHER,
                TrainingTemplateStatus.ACTIVE, config(), "源模板");
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.of(publication()));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(source));
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程",
                        true, NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.CROSS_SCHOOL_ACCESS);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course()));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);

        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(true);
        when(templateRepository.countActiveByOwner(STUDENT_ID)).thenReturn(30L);
        assertThatThrownBy(() -> service.copy(student,
                new CopyTrainingTemplateCommand(PUBLICATION_ID, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_LIMIT);
    }

    @Test
    void listParsesFiltersAndMapsSummary() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID, TrainingOwnerRole.TEACHER,
                TrainingTemplateStatus.ACTIVE, config(), "模板");
        when(templateRepository.listByOwner(TEACHER_ID, TrainingOwnerRole.TEACHER,
                TrainingLevel.PROGRESSIVE, TrainingTemplateStatus.ACTIVE, 1, 10))
                .thenReturn(new PageResult<>(List.of(template), 1, 1, 10));
        when(publicationRepository.countPublishedByTemplate(TEMPLATE_ID)).thenReturn(2L);

        PageResult<TrainingTemplateSummaryView> result = service.list(
                teacher, null, "progressive", null, 1, 10);

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items()).singleElement().satisfies(summary -> {
            assertThat(summary.templateId()).isEqualTo(TEMPLATE_ID);
            assertThat(summary.publishedCourseCount()).isEqualTo(2);
            assertThat(summary.durationSeconds()).isEqualTo(1200);
            assertThat(summary.virtualStudentCount()).isEqualTo(3);
            assertThat(summary.status()).isEqualTo(TrainingTemplateStatus.ACTIVE);
        });
    }

    @Test
    void getRejectsMissingOrArchivedTemplate() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(teacher, TEMPLATE_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_NOT_FOUND);

        TrainingTemplate archived = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ARCHIVED, config(), "模板");
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(archived));
        assertThatThrownBy(() -> service.get(teacher, TEMPLATE_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_NOT_FOUND);
    }

    @Test
    void updateRenamesWithoutConfigChange() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE, config(), "旧名");
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template));
        when(clock.now()).thenReturn(NOW);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.update(teacher, TEMPLATE_ID,
                updateCommand("新名", null, null, false));

        assertThat(view.name()).isEqualTo("新名");
        verify(templateRepository).save(template);
    }

    @Test
    void updateRejectsConfigChangeWhilePublished() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE, config(), "模板");
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template));
        when(publicationRepository.countPublishedByTemplate(TEMPLATE_ID)).thenReturn(1L);

        assertThatThrownBy(() -> service.update(teacher, TEMPLATE_ID,
                updateCommand(null, "新课题", null, false)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_LOCKED);
    }

    @Test
    void updateReplacesMaterialAndConfig() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE, config(), "模板");
        TrainingMaterial oldMaterial = material(MATERIAL_ID, TEACHER_ID,
                TrainingMaterialUsage.TEMPLATE, TrainingMaterialStatus.ATTACHED);
        TrainingMaterial newMaterial = material(NEW_MATERIAL_ID, TEACHER_ID,
                TrainingMaterialUsage.TEMPLATE, TrainingMaterialStatus.UPLOADED);
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template));
        when(materialRepository.listAttachedByTemplate(TEMPLATE_ID))
                .thenReturn(List.of(oldMaterial));
        when(materialRepository.findByIdAndOwner(NEW_MATERIAL_ID, TEACHER_ID))
                .thenReturn(Optional.of(newMaterial));
        when(clock.now()).thenReturn(NOW);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(materialRepository.save(any(TrainingMaterial.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.update(teacher, TEMPLATE_ID,
                updateCommand(null, "新课题", NEW_MATERIAL_ID, false));

        assertThat(view.topic()).isEqualTo("新课题");
        assertThat(view.referenceMaterial()).isNotNull();
        assertThat(view.referenceMaterial().filename()).isEqualTo("handout.pdf");
        assertThat(oldMaterial.status()).isEqualTo(TrainingMaterialStatus.DELETED);
        assertThat(newMaterial.status()).isEqualTo(TrainingMaterialStatus.ATTACHED);
        verify(materialStorage).delete(oldMaterial.objectKey());
        verify(materialRepository, times(2)).save(any(TrainingMaterial.class));
    }

    @Test
    void updateRemovesMaterial() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE, configWithMaterial(),
                "模板");
        TrainingMaterial oldMaterial = material(MATERIAL_ID, TEACHER_ID,
                TrainingMaterialUsage.TEMPLATE, TrainingMaterialStatus.ATTACHED);
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template));
        when(materialRepository.listAttachedByTemplate(TEMPLATE_ID))
                .thenReturn(List.of(oldMaterial));
        when(clock.now()).thenReturn(NOW);
        when(templateRepository.save(any(TrainingTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(materialRepository.save(any(TrainingMaterial.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingTemplateDetailView view = service.update(teacher, TEMPLATE_ID,
                updateCommand(null, null, null, true));

        assertThat(view.referenceMaterial()).isNull();
        assertThat(oldMaterial.status()).isEqualTo(TrainingMaterialStatus.DELETED);
        verify(materialStorage).delete(oldMaterial.objectKey());
    }

    @Test
    void deleteArchivesOwnedTemplateAndIsIdempotentForMissing() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE, config(), "模板");
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template));
        when(clock.now()).thenReturn(NOW);

        service.delete(teacher, TEMPLATE_ID);

        verify(lifecycle).archiveAndClean(template, NOW);

        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(teacher, TEMPLATE_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_NOT_FOUND);
    }

    @Test
    void taskConfigReturnsTeacherTemplateConfiguration() {
        TrainingTemplate template = template(TEMPLATE_ID, TEACHER_ID,
                TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE, config(), "模板");
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template));

        TaskTemplateConfigView view = service.taskConfig(teacher, TEMPLATE_ID);

        assertThat(view.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.name()).isEqualTo("模板");
        assertThat(view.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(view.topic()).isEqualTo("课题");
        verify(access).requireTeacher(teacher);
    }

    private void stubCopyContext(TrainingTemplate source) {
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication()));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(source));
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course()));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(true);
        when(clock.now()).thenReturn(NOW);
    }

    private CurrentUser user(UUID accountId, AccountType type) {
        return new CurrentUser(new AccountId(accountId), new SchoolId(SCHOOL_ID), type);
    }

    private TrainingConfigSnapshot config() {
        return configFactory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, null, null, null);
    }

    private TrainingConfigSnapshot configWithMaterial() {
        TrainingReferenceMaterial reference = new TrainingReferenceMaterial(
                "handout.pdf", "training-materials/handout.pdf", "application/pdf", 10,
                "正文", 2);
        return configFactory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, null, null, reference);
    }

    private TrainingTemplate template(UUID id, UUID ownerId, TrainingOwnerRole role,
            TrainingTemplateStatus status, TrainingConfigSnapshot config, String name) {
        TrainingTemplate template = TrainingTemplate.createManual(id, SCHOOL_ID, ownerId, role,
                name, TrainingLevel.PROGRESSIVE, config, NOW);
        if (status == TrainingTemplateStatus.ARCHIVED) {
            template.archive(NOW);
        }
        return template;
    }

    private TrainingTemplatePublication publication() {
        return TrainingTemplatePublication.publish(PUBLICATION_ID, TEMPLATE_ID, COURSE_ID,
                TEACHER_ID, NOW);
    }

    private CourseInfo course() {
        return new CourseInfo(COURSE_ID, SCHOOL_ID, "课程", true, NOW.plusSeconds(3600));
    }

    private TrainingMaterial material(UUID id, UUID ownerId, TrainingMaterialUsage usage,
            TrainingMaterialStatus status) {
        TrainingMaterial material = TrainingMaterial.create(id, ownerId, usage, "handout.pdf",
                "application/pdf", 10, "training-materials/handout.pdf", "正文", NOW,
                NOW.plusSeconds(3600));
        if (status == TrainingMaterialStatus.USED) {
            material.markUsed();
        } else if (status == TrainingMaterialStatus.ATTACHED) {
            material.attachTo(TEMPLATE_ID);
        }
        return material;
    }

    private CreateTrainingTemplateCommand createCommand(UUID materialId) {
        return new CreateTrainingTemplateCommand(null, "模板", "progressive", "课题",
                null, null, null, null, null, materialId);
    }

    private UpdateTrainingTemplateCommand updateCommand(String name, String topic,
            UUID materialId, boolean removeMaterial) {
        return new UpdateTrainingTemplateCommand(name, null, topic, null, null, null,
                null, null, materialId, removeMaterial);
    }
}
