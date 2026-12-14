package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m6training.application.command.CreateTrainingSessionCommand;
import com.shijiangtai.m6training.application.view.TrainingSessionView;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingError;
import com.shijiangtai.m6training.domain.TrainingException;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingMaterial;
import com.shijiangtai.m6training.domain.TrainingMaterialRepository;
import com.shijiangtai.m6training.domain.TrainingMaterialStatus;
import com.shijiangtai.m6training.domain.TrainingMaterialUsage;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingSessionMeta;
import com.shijiangtai.m6training.domain.TrainingSessionMetaRepository;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplatePublication;
import com.shijiangtai.m6training.domain.TrainingTemplatePublicationRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort.CourseInfo;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort.ClassroomSession;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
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
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class TrainingSessionServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID PUBLICATION_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID MATERIAL_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingTemplateRepository templateRepository;
    @Mock
    private TrainingTemplatePublicationRepository publicationRepository;
    @Mock
    private TrainingMaterialRepository materialRepository;
    @Mock
    private TrainingSessionMetaRepository sessionMetaRepository;
    @Mock
    private TrainingClassroomPort classroomPort;
    @Mock
    private CourseDirectoryPort courseDirectoryPort;
    @Mock
    private M6Access access;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clock;

    private final TrainingConfigFactory configFactory = new TrainingConfigFactory();
    private TrainingSessionServiceImpl service;

    private final CurrentUser student = user(STUDENT_ID, AccountType.STUDENT);

    @BeforeEach
    void setUp() {
        service = new TrainingSessionServiceImpl(templateRepository, publicationRepository,
                materialRepository, sessionMetaRepository, classroomPort, courseDirectoryPort,
                configFactory, access, idGenerator, clock);
    }

    @Test
    void rejectsBothTemplateAndPublication() {
        CreateTrainingSessionCommand command = new CreateTrainingSessionCommand(
                TEMPLATE_ID, PUBLICATION_ID, null, null, null, null, null);

        assertThatThrownBy(() -> service.create(student, command))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_CONFIG_INVALID);
    }

    @Test
    void createsSessionFromTeacherPublication() {
        stubPublicationFlow();
        when(idGenerator.nextId()).thenReturn(SESSION_ID);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(session(
                SESSION_ID, STUDENT_ID, COURSE_ID, "preparing", null)));

        TrainingSessionView view = service.create(student, new CreateTrainingSessionCommand(
                null, PUBLICATION_ID, "progressive", null, null, null, null));

        assertThat(view.sessionId()).isEqualTo(SESSION_ID);
        assertThat(view.status()).isEqualTo("preparing");
        assertThat(view.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.publicationId()).isEqualTo(PUBLICATION_ID);
        assertThat(view.courseId()).isEqualTo(COURSE_ID);
        assertThat(view.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(view.recommendedDurationMs()).isEqualTo(900_000);
        assertThat(view.maxDurationMs()).isEqualTo(1_200_000);
        assertThat(view.publicConfig().topic()).isEqualTo("课题");
        assertThat(view.publicConfig().virtualStudentCount()).isEqualTo(3);
        verify(access).requireStudent(student);
        verify(classroomPort).create(SESSION_ID, STUDENT_ID, COURSE_ID, NOW);
        verify(sessionMetaRepository).save(any(TrainingSessionMeta.class));
    }

    @Test
    void publicationSessionRejectsMissingOrUnpublishedPublication() {
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, publicationCommand()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_NOT_FOUND);

        TrainingTemplatePublication unpublished = TrainingTemplatePublication.publish(
                PUBLICATION_ID, TEMPLATE_ID, COURSE_ID, TEACHER_ID, NOW);
        unpublished.unpublish(com.shijiangtai.m6training.domain.TrainingUnpublishReason.MANUAL,
                NOW);
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(unpublished));
        assertThatThrownBy(() -> service.create(student, publicationCommand()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_UNAVAILABLE);
    }

    @Test
    void publicationSessionRejectsUnavailableTemplateCourseOrMembership() {
        when(clock.now()).thenReturn(NOW);
        TrainingTemplatePublication publication = publication();
        when(publicationRepository.findById(PUBLICATION_ID)).thenReturn(Optional.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, publicationCommand()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_UNAVAILABLE);

        TrainingTemplate template = template();
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(template));
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, publicationCommand()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_PUBLICATION_UNAVAILABLE);

        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程",
                        true, NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.create(student, publicationCommand()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.CROSS_SCHOOL_ACCESS);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.create(student, publicationCommand()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);
    }

    @Test
    void publicationSessionRejectsLevelMismatch() {
        stubPublicationFlow();
        CreateTrainingSessionCommand command = new CreateTrainingSessionCommand(
                null, PUBLICATION_ID, "mock_exam", null, null, null, null);

        assertThatThrownBy(() -> service.create(student, command))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_CONFIG_INVALID);
    }

    @Test
    void createsSessionFromOwnPersonalTemplate() {
        TrainingTemplate template = template(TrainingOwnerRole.STUDENT, STUDENT_ID);
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, STUDENT_ID))
                .thenReturn(Optional.of(template));
        when(clock.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(SESSION_ID);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(session(
                SESSION_ID, STUDENT_ID, null, "preparing", null)));

        TrainingSessionView view = service.create(student, new CreateTrainingSessionCommand(
                TEMPLATE_ID, null, null, null, null, null, null));

        assertThat(view.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.publicationId()).isNull();
        assertThat(view.courseId()).isNull();
        assertThat(view.status()).isEqualTo("preparing");
        verify(classroomPort).create(SESSION_ID, STUDENT_ID, null, NOW);
    }

    @Test
    void personalTemplateSessionRejectsMissingOrMismatchedTemplate() {
        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, STUDENT_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                TEMPLATE_ID, null, null, null, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_UNAVAILABLE);

        when(templateRepository.findByIdAndOwner(TEMPLATE_ID, STUDENT_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.STUDENT, STUDENT_ID)));
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                TEMPLATE_ID, null, "mock_exam", null, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_CONFIG_INVALID);
    }

    @Test
    void createsFreeSessionWithDefaults() {
        when(clock.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(SESSION_ID);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(session(
                SESSION_ID, STUDENT_ID, null, "preparing", null)));

        TrainingSessionView view = service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", null, null, null, null));

        assertThat(view.templateId()).isNull();
        assertThat(view.publicationId()).isNull();
        assertThat(view.courseId()).isNull();
        assertThat(view.publicConfig().topic()).isEqualTo("自由训练");
        assertThat(view.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        verify(classroomPort).create(SESSION_ID, STUDENT_ID, null, NOW);
    }

    @Test
    void freeSessionValidatesCourseAndMaterial() {
        when(clock.now()).thenReturn(NOW);
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", COURSE_ID, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(false)));
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", COURSE_ID, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(
                new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程", true,
                        NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", COURSE_ID, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.CROSS_SCHOOL_ACCESS);

        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", COURSE_ID, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);
    }

    @Test
    void freeSessionRejectsMissingLevelAndInvalidMaterial() {
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, null, null, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);

        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", null, null, null, MATERIAL_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);

        TrainingMaterial expired = TrainingMaterial.create(MATERIAL_ID, STUDENT_ID,
                TrainingMaterialUsage.FREE_SESSION, "handout.pdf", "application/pdf", 10,
                "training-materials/handout.pdf", "正文", NOW.minusSeconds(7200),
                NOW.minusSeconds(1));
        when(clock.now()).thenReturn(NOW);
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", null, null, null, MATERIAL_ID)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);
    }

    @Test
    void freeSessionMarksMaterialUsed() {
        TrainingMaterial material = TrainingMaterial.create(MATERIAL_ID, STUDENT_ID,
                TrainingMaterialUsage.FREE_SESSION, "handout.pdf", "application/pdf", 10,
                "training-materials/handout.pdf", "正文", NOW.minusSeconds(60),
                NOW.plusSeconds(3600));
        when(clock.now()).thenReturn(NOW);
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.of(material));
        when(idGenerator.nextId()).thenReturn(SESSION_ID);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(session(
                SESSION_ID, STUDENT_ID, null, "preparing", null)));

        service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", null, null, null, MATERIAL_ID));

        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.USED);
        verify(materialRepository).save(material);
    }

    @Test
    void createTranslatesActiveSessionRaceAndMissingClassroomRow() {
        when(clock.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(SESSION_ID);
        when(sessionMetaRepository.save(any(TrainingSessionMeta.class)))
                .thenThrow(new DataIntegrityViolationException("active session"));

        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", null, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_SESSION_ACTIVE);

        when(sessionMetaRepository.save(any(TrainingSessionMeta.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(student, new CreateTrainingSessionCommand(
                null, null, "progressive", null, null, null, null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
    }

    @Test
    void getReturnsOwnedSessionAndRejectsForeignOrMissing() {
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(student, SESSION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);

        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(session(
                SESSION_ID, UUID.randomUUID(), null, "preparing", null)));
        assertThatThrownBy(() -> service.get(student, SESSION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.FORBIDDEN);

        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(session(
                SESSION_ID, STUDENT_ID, null, "preparing", null)));
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(student, SESSION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);

        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(SESSION_ID, null, null, null)));
        TrainingSessionView view = service.get(student, SESSION_ID);
        assertThat(view.sessionId()).isEqualTo(SESSION_ID);
        assertThat(view.status()).isEqualTo("preparing");
    }

    @Test
    void endUpdatesInProgressSessionWithDuration() {
        ClassroomSession inProgress = session(SESSION_ID, STUDENT_ID, null, "in_progress",
                NOW.minusSeconds(120));
        ClassroomSession ended = session(SESSION_ID, STUDENT_ID, null, "ended",
                NOW.minusSeconds(120));
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(inProgress), Optional.of(ended));
        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(SESSION_ID, null, null, null)));
        when(clock.now()).thenReturn(NOW);

        TrainingSessionView view = service.end(student, SESSION_ID);

        assertThat(view.status()).isEqualTo("ended");
        verify(classroomPort).updateStatus(SESSION_ID, "ended", NOW, 120_000L);
    }

    @Test
    void endCancelsPreparingSessionAndLeavesTerminalSessionUntouched() {
        ClassroomSession preparing = session(SESSION_ID, STUDENT_ID, null, "preparing", null);
        ClassroomSession cancelled = session(SESSION_ID, STUDENT_ID, null, "cancelled", null);
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(preparing), Optional.of(cancelled));
        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(SESSION_ID, null, null, null)));
        when(clock.now()).thenReturn(NOW);

        TrainingSessionView view = service.end(student, SESSION_ID);
        assertThat(view.status()).isEqualTo("cancelled");
        verify(classroomPort).updateStatus(SESSION_ID, "cancelled", NOW, null);

        ClassroomSession ended = session(SESSION_ID, STUDENT_ID, null, "ended", null);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(ended));
        TrainingSessionView endedView = service.end(student, SESSION_ID);
        assertThat(endedView.status()).isEqualTo("ended");
        verify(classroomPort, never()).updateStatus(
                SESSION_ID, "ended", NOW, null);
    }

    @Test
    void cancelHandlesPreparingCancelledAndInProgressSessions() {
        ClassroomSession preparing = session(SESSION_ID, STUDENT_ID, null, "preparing", null);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(preparing));
        when(clock.now()).thenReturn(NOW);

        service.cancel(student, SESSION_ID);
        verify(classroomPort).updateStatus(SESSION_ID, "cancelled", NOW, null);

        ClassroomSession cancelled = session(SESSION_ID, STUDENT_ID, null, "cancelled", null);
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(cancelled));
        service.cancel(student, SESSION_ID);
        verify(classroomPort, times(1)).updateStatus(SESSION_ID, "cancelled", NOW, null);

        ClassroomSession inProgress = session(SESSION_ID, STUDENT_ID, null, "in_progress",
                NOW.minusSeconds(10));
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.of(inProgress));
        assertThatThrownBy(() -> service.cancel(student, SESSION_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);
    }

    private void stubPublicationFlow() {
        when(publicationRepository.findById(PUBLICATION_ID))
                .thenReturn(Optional.of(publication()));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(template()));
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.of(course(true)));
        when(courseDirectoryPort.isActiveStudent(COURSE_ID, STUDENT_ID)).thenReturn(true);
        when(clock.now()).thenReturn(NOW);
    }

    private CreateTrainingSessionCommand publicationCommand() {
        return new CreateTrainingSessionCommand(
                null, PUBLICATION_ID, null, null, null, null, null);
    }

    private CurrentUser user(UUID accountId, AccountType type) {
        return new CurrentUser(new AccountId(accountId), new SchoolId(SCHOOL_ID), type);
    }

    private TrainingConfigSnapshot config() {
        return configFactory.snapshot(TrainingLevel.PROGRESSIVE, "课题", null,
                null, null, null, null, null);
    }

    private TrainingTemplate template() {
        return template(TrainingOwnerRole.TEACHER, TEACHER_ID);
    }

    private TrainingTemplate template(TrainingOwnerRole role, UUID ownerId) {
        return TrainingTemplate.createManual(TEMPLATE_ID, SCHOOL_ID, ownerId, role,
                "模板", TrainingLevel.PROGRESSIVE, config(), NOW);
    }

    private TrainingTemplatePublication publication() {
        return TrainingTemplatePublication.publish(PUBLICATION_ID, TEMPLATE_ID, COURSE_ID,
                TEACHER_ID, NOW);
    }

    private CourseInfo course(boolean active) {
        return new CourseInfo(COURSE_ID, SCHOOL_ID, "课程", active,
                NOW.plusSeconds(3600));
    }

    private ClassroomSession session(UUID sessionId, UUID studentId, UUID courseId,
            String status, Instant startedAt) {
        return new ClassroomSession(sessionId, studentId, courseId, status, startedAt,
                "ended".equals(status) || "cancelled".equals(status) ? NOW : null,
                null, NOW);
    }

    private TrainingSessionMeta meta(UUID sessionId, UUID templateId, UUID publicationId,
            UUID courseId) {
        return new TrainingSessionMeta(sessionId, templateId, publicationId,
                TrainingLevel.PROGRESSIVE,
                configFactory.free(TrainingLevel.PROGRESSIVE, courseId, "课题", null, null),
                NOW);
    }
}
