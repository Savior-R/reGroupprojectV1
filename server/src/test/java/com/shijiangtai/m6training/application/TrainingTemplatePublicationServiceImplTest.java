package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m6training.application.command.PublishTrainingTemplateCommand;
import com.shijiangtai.m6training.application.view.StudentTemplateCardView;
import com.shijiangtai.m6training.application.view.StudentTemplateDetailView;
import com.shijiangtai.m6training.application.view.TrainingPublicationView;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingError;
import com.shijiangtai.m6training.domain.TrainingException;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingPublicationStatus;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplatePublication;
import com.shijiangtai.m6training.domain.TrainingTemplatePublicationRepository;
import com.shijiangtai.m6training.domain.TrainingTemplatePublicationRepository.PublicationRow;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateSourceType;
import com.shijiangtai.m6training.domain.TrainingTemplateStatus;
import com.shijiangtai.m6training.domain.TrainingUnpublishReason;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort.CourseInfo;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.PageResult;
import com.shijiangtai.shared.domain.SchoolId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class TrainingTemplatePublicationServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID PUBLICATION_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingTemplateRepository templateRepository;
    @Mock
    private TrainingTemplatePublicationRepository publicationRepository;
    @Mock
    private TrainingTemplateLifecycle lifecycle;
    @Mock
    private CourseDirectoryPort courseDirectoryPort;
    @Mock
    private M6Access access;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clock;

    private final TrainingConfigFactory configFactory = new TrainingConfigFactory();
    private TrainingTemplatePublicationServiceImpl service;

    private final CurrentUser teacher = user(TEACHER_ID, AccountType.TEACHER);
    private final CurrentUser student = user(STUDENT_ID, AccountType.STUDENT);

    @BeforeEach
    void setUp() {
        service = new TrainingTemplatePublicationServiceImpl(templateRepository,
                publicationRepository, lifecycle, courseDirectoryPort, access, idGenerator,
                clock);
    }

    @Test
    void publishCreatesPublicationForActiveTeacherTemplate() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER, TrainingTemplateStatus.ACTIVE)));
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveTeacher(COURSE_ID, TEACHER_ID)).thenReturn(true);
        when(publicationRepository.findPublished(TEMPLATE_ID, COURSE_ID))
                .thenReturn(Optional.empty());
        when(idGenerator.nextId()).thenReturn(PUBLICATION_ID);
        when(publicationRepository.save(any(TrainingTemplatePublication.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingPublicationView view = service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID));

        assertThat(view.publicationId()).isEqualTo(PUBLICATION_ID);
        assertThat(view.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.templateName()).isEqualTo("模板");
        assertThat(view.topic()).isEqualTo("课题");
        assertThat(view.courseId()).isEqualTo(COURSE_ID);
        assertThat(view.courseName()).isEqualTo("课程");
        assertThat(view.status()).isEqualTo("published");
        assertThat(view.publishedAt()).isEqualTo(NOW);
        assertThat(view.maxDurationSeconds()).isEqualTo(1200);
        assertThat(view.virtualStudentCount()).isEqualTo(3);
        verify(access).requireTeacher(teacher);
        verify(publicationRepository).save(any(TrainingTemplatePublication.class));
    }

    @Test
    void publishRejectsMissingCourseId() {
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID, null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
    }

    @Test
    void publishRejectsMissingInactiveOrStudentOwnedTemplate() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_NOT_FOUND);

        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ARCHIVED)));
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_UNAVAILABLE);

        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.STUDENT,
                        TrainingTemplateStatus.ACTIVE)));
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_UNAVAILABLE);
    }

    @Test
    void publishRejectsIneligibleCourse() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ACTIVE)));
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);

        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程",
                        true, NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.CROSS_SCHOOL_ACCESS);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(false)));
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveTeacher(COURSE_ID, TEACHER_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);
    }

    @Test
    void publishRejectsDuplicateAndTranslatesConstraintRace() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, TEACHER_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ACTIVE)));
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveTeacher(COURSE_ID, TEACHER_ID)).thenReturn(true);
        when(publicationRepository.findPublished(TEMPLATE_ID, COURSE_ID))
                .thenReturn(Optional.of(publication()));
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_EXISTS);

        when(publicationRepository.findPublished(TEMPLATE_ID, COURSE_ID))
                .thenReturn(Optional.empty());
        when(idGenerator.nextId()).thenReturn(PUBLICATION_ID);
        when(publicationRepository.save(any(TrainingTemplatePublication.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));
        assertThatThrownBy(() -> service.publish(teacher, TEMPLATE_ID,
                new PublishTrainingTemplateCommand(COURSE_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_EXISTS);
    }

    @Test
    void unpublishMarksPublicationAndCancelsPreparingSessions() {
        TrainingTemplatePublication publication = publication();
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ACTIVE)));
        when(clock.now()).thenReturn(NOW);

        service.unpublish(teacher, PUBLICATION_ID);

        assertThat(publication.status()).isEqualTo(TrainingPublicationStatus.UNPUBLISHED);
        assertThat(publication.unpublishReason()).isEqualTo(TrainingUnpublishReason.MANUAL);
        verify(publicationRepository).save(publication);
        verify(lifecycle).cancelPreparingSessions(TEMPLATE_ID, NOW);
    }

    @Test
    void unpublishRejectsMissingForeignAndAlreadyUnpublishedPublication() {
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.unpublish(teacher, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_NOT_FOUND);

        TrainingTemplatePublication publication = publication();
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.unpublish(teacher, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_NOT_FOUND);

        TrainingTemplate foreign = TrainingTemplate.createManual(TEMPLATE_ID, SCHOOL_ID,
                UUID.randomUUID(), TrainingOwnerRole.TEACHER, "模板",
                TrainingLevel.PROGRESSIVE, config(), NOW);
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.unpublish(teacher, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.FORBIDDEN);

        TrainingTemplatePublication alreadyUnpublished = publication();
        alreadyUnpublished.unpublish(TrainingUnpublishReason.MANUAL, NOW);
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(alreadyUnpublished));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ACTIVE)));
        service.unpublish(teacher, PUBLICATION_ID);
        verify(publicationRepository, never()).save(alreadyUnpublished);
    }

    @Test
    void listMineMapsPublicationRows() {
        PublicationRow row = new PublicationRow(PUBLICATION_ID, TEMPLATE_ID, "模板",
                TrainingLevel.PROGRESSIVE, "课题", TrainingTemplateSourceType.MANUAL,
                COURSE_ID, "课程", TrainingPublicationStatus.UNPUBLISHED, NOW,
                NOW.plusSeconds(60), TrainingUnpublishReason.MANUAL, 1200, 3, false);
        when(publicationRepository.listByOwner(TEACHER_ID, TEMPLATE_ID, COURSE_ID,
                TrainingPublicationStatus.UNPUBLISHED, 1, 10))
                .thenReturn(new PageResult<>(List.of(row), 1, 1, 10));

        PageResult<TrainingPublicationView> result = service.listMine(
                teacher, TEMPLATE_ID, COURSE_ID, "unpublished", 1, 10);

        assertThat(result.items()).singleElement().satisfies(view -> {
            assertThat(view.publicationId()).isEqualTo(PUBLICATION_ID);
            assertThat(view.status()).isEqualTo("unpublished");
            assertThat(view.unpublishReason()).isEqualTo("manual");
            assertThat(view.maxDurationSeconds()).isEqualTo(1200);
        });
    }

    @Test
    void listForStudentMapsVisibleCards() {
        PublicationRow row = new PublicationRow(PUBLICATION_ID, TEMPLATE_ID, "模板",
                TrainingLevel.PROGRESSIVE, "课题", TrainingTemplateSourceType.MANUAL,
                COURSE_ID, "课程", TrainingPublicationStatus.PUBLISHED, NOW, null, null,
                1200, 3, true);
        when(publicationRepository.listStudentVisible(STUDENT_ID, SCHOOL_ID,
                TrainingLevel.PROGRESSIVE, COURSE_ID, 1, 10))
                .thenReturn(new PageResult<>(List.of(row), 1, 1, 10));

        PageResult<StudentTemplateCardView> result = service.listForStudent(
                student, "progressive", COURSE_ID, 1, 10);

        assertThat(result.items()).singleElement().satisfies(card -> {
            assertThat(card.publicationId()).isEqualTo(PUBLICATION_ID);
            assertThat(card.name()).isEqualTo("模板");
            assertThat(card.durationMs()).isEqualTo(1_200_000);
            assertThat(card.virtualStudentCount()).isEqualTo(3);
            assertThat(card.copied()).isTrue();
        });
    }

    @Test
    void getForStudentReturnsPublishedDetail() {
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication()));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ACTIVE)));
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(true);
        when(templateRepository.existsActiveCopy(STUDENT_ID, PUBLICATION_ID)).thenReturn(true);

        StudentTemplateDetailView view = service.getForStudent(student, PUBLICATION_ID);

        assertThat(view.publicationId()).isEqualTo(PUBLICATION_ID);
        assertThat(view.name()).isEqualTo("模板");
        assertThat(view.topic()).isEqualTo("课题");
        assertThat(view.courseId()).isEqualTo(COURSE_ID);
        assertThat(view.courseName()).isEqualTo("课程");
        assertThat(view.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(view.recommendedDurationMs()).isEqualTo(900_000);
        assertThat(view.maxDurationMs()).isEqualTo(1_200_000);
        assertThat(view.dimensions()).hasSize(5);
        assertThat(view.virtualStudents()).hasSize(3);
        assertThat(view.copied()).isTrue();
    }

    @Test
    void getForStudentRejectsInvalidPublicationAndTemplate() {
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_NOT_FOUND);

        TrainingTemplatePublication unpublished = publication();
        unpublished.unpublish(TrainingUnpublishReason.MANUAL, NOW);
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(unpublished));
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_UNAVAILABLE);

        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication()));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_UNAVAILABLE);
    }

    @Test
    void getForStudentRejectsIneligibleCourse() {
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication()));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER,
                        TrainingTemplateStatus.ACTIVE)));
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_UNAVAILABLE);

        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程",
                        true, NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.CROSS_SCHOOL_ACCESS);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(false)));
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_UNAVAILABLE);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.getForStudent(student, PUBLICATION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);
    }

    private CurrentUser user(UUID accountId, AccountType type) {
        return new CurrentUser(new AccountId(accountId), new SchoolId(SCHOOL_ID), type);
    }

    private TrainingConfigSnapshot config() {
        return configFactory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, null, null, null);
    }

    private TrainingTemplate template(TrainingOwnerRole role, TrainingTemplateStatus status) {
        TrainingTemplate template = TrainingTemplate.createManual(TEMPLATE_ID, SCHOOL_ID,
                TEACHER_ID, role, "模板", TrainingLevel.PROGRESSIVE, config(), NOW);
        if (status == TrainingTemplateStatus.ARCHIVED) {
            template.archive(NOW);
        }
        return template;
    }

    private TrainingTemplatePublication publication() {
        return TrainingTemplatePublication.publish(PUBLICATION_ID, TEMPLATE_ID, COURSE_ID,
                TEACHER_ID, NOW);
    }

    private CourseInfo course(boolean active) {
        return new CourseInfo(COURSE_ID, SCHOOL_ID, "课程", active,
                NOW.plusSeconds(3600));
    }
}
