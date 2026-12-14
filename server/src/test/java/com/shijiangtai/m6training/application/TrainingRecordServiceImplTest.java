package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m6training.application.command.SelectTrainingRecordCommand;
import com.shijiangtai.m6training.application.event.TrainingRecordCleanupRequestedEvent;
import com.shijiangtai.m6training.application.view.TrainingRecordSelectionView;
import com.shijiangtai.m6training.application.view.TrainingRecordView;
import com.shijiangtai.m6training.domain.TrainingError;
import com.shijiangtai.m6training.domain.TrainingException;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingRecord;
import com.shijiangtai.m6training.domain.TrainingRecordRepository;
import com.shijiangtai.m6training.domain.TrainingRecordStatus;
import com.shijiangtai.m6training.domain.TrainingSessionMeta;
import com.shijiangtai.m6training.domain.TrainingSessionMetaRepository;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort.ClassroomSession;
import com.shijiangtai.m6training.domain.port.TrainingEvaluationPort;
import com.shijiangtai.m6training.domain.port.TrainingEvaluationPort.EvaluationState;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.PageResult;
import com.shijiangtai.shared.domain.SchoolId;
import java.math.BigDecimal;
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
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class TrainingRecordServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID SESSION_2_ID = UUID.randomUUID();
    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID RECORD_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingRecordRepository recordRepository;
    @Mock
    private TrainingSessionMetaRepository sessionMetaRepository;
    @Mock
    private TrainingClassroomPort classroomPort;
    @Mock
    private TrainingEvaluationPort evaluationPort;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private M6Access access;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clock;

    private final TrainingConfigFactory configFactory = new TrainingConfigFactory();
    private TrainingRecordServiceImpl service;

    private final CurrentUser student = new CurrentUser(new AccountId(STUDENT_ID),
            new SchoolId(SCHOOL_ID), AccountType.STUDENT);

    @BeforeEach
    void setUp() {
        service = new TrainingRecordServiceImpl(recordRepository, sessionMetaRepository,
                classroomPort, evaluationPort, eventPublisher, access, idGenerator, clock);
    }

    @Test
    void selectRejectsMissingSessionId() {
        assertThatThrownBy(() -> service.select(student, new SelectTrainingRecordCommand(null)))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
    }

    @Test
    void selectRejectsMissingForeignDuplicateAndIneligibleSessions() {
        when(classroomPort.find(SESSION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);

        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, UUID.randomUUID(), "ended")));
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.FORBIDDEN);

        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "ended")));
        when(recordRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(record(RECORD_ID, SESSION_ID, null,
                        TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.DUPLICATE_RESOURCE);

        when(recordRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "selected")));
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.DUPLICATE_RESOURCE);

        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "in_progress")));
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_NOT_ELIGIBLE);
    }

    @Test
    void selectRejectsIncompleteRecordingAndMissingMeta() {
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "ended")));
        when(recordRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(classroomPort.allStreamsUploaded(SESSION_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RECORDING_INCOMPLETE);

        when(classroomPort.allStreamsUploaded(SESSION_ID)).thenReturn(true);
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);
    }

    @Test
    void selectCreatesRecordAndRequestsEvaluation() {
        TrainingSessionMeta meta = meta(SESSION_ID, TEMPLATE_ID);
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "ended")));
        when(recordRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(classroomPort.allStreamsUploaded(SESSION_ID)).thenReturn(true);
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(meta));
        when(clock.now()).thenReturn(NOW);
        when(recordRepository.listActiveByGroup(STUDENT_ID, TEMPLATE_ID)).thenReturn(List.of());
        when(idGenerator.nextId()).thenReturn(RECORD_ID);
        when(recordRepository.save(any(TrainingRecord.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingRecordSelectionView selection = service.select(student, command());

        assertThat(selection.deletedRecordId()).isNull();
        TrainingRecordView view = selection.record();
        assertThat(view.recordId()).isEqualTo(RECORD_ID);
        assertThat(view.sessionId()).isEqualTo(SESSION_ID);
        assertThat(view.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(view.topic()).isEqualTo("课题");
        assertThat(view.status()).isEqualTo("selected");
        assertThat(view.evaluationStatus()).isEqualTo("pending");
        assertThat(view.reportAvailable()).isFalse();
        assertThat(view.remainingDays()).isEqualTo(31);
        verify(recordRepository).lockGroup(STUDENT_ID, TEMPLATE_ID);
        verify(classroomPort).updateStatus(SESSION_ID, "selected", null, null);
        verify(evaluationPort).requestEvaluation(any());
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void selectEvictsOldestRecordWhenGroupIsFull() {
        TrainingRecord first = record(UUID.randomUUID(), SESSION_ID, null,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        TrainingRecord second = record(UUID.randomUUID(), SESSION_ID, null,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        TrainingRecord third = record(UUID.randomUUID(), SESSION_ID, null,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        TrainingSessionMeta meta = meta(SESSION_ID, null);
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "reviewing")));
        when(recordRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(classroomPort.allStreamsUploaded(SESSION_ID)).thenReturn(true);
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(meta));
        when(clock.now()).thenReturn(NOW);
        when(recordRepository.listActiveByGroup(STUDENT_ID, null))
                .thenReturn(List.of(first, second, third));
        when(idGenerator.nextId()).thenReturn(RECORD_ID);
        when(recordRepository.save(any(TrainingRecord.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingRecordSelectionView selection = service.select(student, command());

        assertThat(selection.deletedRecordId()).isEqualTo(first.id());
        assertThat(first.status()).isEqualTo(TrainingRecordStatus.DELETED);
        verify(eventPublisher).publishEvent(
                new TrainingRecordCleanupRequestedEvent(first.id()));
        verify(recordRepository, org.mockito.Mockito.times(2)).save(any());
    }

    @Test
    void selectIgnoresExpiredRecordsWhenCountingGroup() {
        TrainingRecord expired = record(UUID.randomUUID(), SESSION_ID, null,
                TrainingRecordStatus.SELECTED, NOW.minusSeconds(1));
        TrainingSessionMeta meta = meta(SESSION_ID, null);
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "ended")));
        when(recordRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(classroomPort.allStreamsUploaded(SESSION_ID)).thenReturn(true);
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(meta));
        when(clock.now()).thenReturn(NOW);
        when(recordRepository.listActiveByGroup(STUDENT_ID, null)).thenReturn(List.of(expired));
        when(idGenerator.nextId()).thenReturn(RECORD_ID);
        when(recordRepository.save(any(TrainingRecord.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingRecordSelectionView selection = service.select(student, command());

        assertThat(selection.deletedRecordId()).isNull();
        assertThat(expired.status()).isEqualTo(TrainingRecordStatus.SELECTED);
        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void selectTranslatesDuplicateConstraintRace() {
        TrainingSessionMeta meta = meta(SESSION_ID, TEMPLATE_ID);
        when(classroomPort.find(SESSION_ID))
                .thenReturn(Optional.of(session(SESSION_ID, STUDENT_ID, "ended")));
        when(recordRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());
        when(classroomPort.allStreamsUploaded(SESSION_ID)).thenReturn(true);
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(meta));
        when(clock.now()).thenReturn(NOW);
        when(recordRepository.listActiveByGroup(STUDENT_ID, TEMPLATE_ID)).thenReturn(List.of());
        when(idGenerator.nextId()).thenReturn(RECORD_ID);
        when(recordRepository.save(any(TrainingRecord.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.select(student, command()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.DUPLICATE_RESOURCE);
    }

    @Test
    void listMapsRecordsAndSkipsMissingMeta() {
        TrainingRecord first = record(RECORD_ID, SESSION_ID, TEMPLATE_ID,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        TrainingRecord second = record(UUID.randomUUID(), SESSION_2_ID, TEMPLATE_ID,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        when(clock.now()).thenReturn(NOW);
        when(recordRepository.listByStudent(STUDENT_ID, null, NOW, 1, 10))
                .thenReturn(new PageResult<>(List.of(first, second), 2, 1, 10));
        when(sessionMetaRepository.findBySessionIds(List.of(SESSION_ID, SESSION_2_ID)))
                .thenReturn(Map.of(SESSION_ID, meta(SESSION_ID, TEMPLATE_ID)));
        when(evaluationPort.findState(RECORD_ID)).thenReturn(Optional.of(new EvaluationState(
                UUID.randomUUID(), "completed", new BigDecimal("85.0"), null, null, NOW)));

        PageResult<TrainingRecordView> result = service.list(student, null, 1, 10);

        assertThat(result.total()).isEqualTo(2);
        assertThat(result.items()).singleElement().satisfies(view -> {
            assertThat(view.recordId()).isEqualTo(RECORD_ID);
            assertThat(view.evaluationStatus()).isEqualTo("completed");
            assertThat(view.totalScore()).isEqualByComparingTo("85.0");
            assertThat(view.reportAvailable()).isTrue();
        });

        when(recordRepository.listByStudent(STUDENT_ID, TrainingRecordStatus.EXPIRED, NOW, 1, 10))
                .thenReturn(new PageResult<>(List.of(), 0, 1, 10));
        assertThat(service.list(student, "expired", 1, 10).items()).isEmpty();
    }

    @Test
    void getMarksRecordEvaluatedWhenEvaluationIsTerminal() {
        TrainingRecord record = record(RECORD_ID, SESSION_ID, TEMPLATE_ID,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.of(record));
        when(clock.now()).thenReturn(NOW);
        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(SESSION_ID, TEMPLATE_ID)));
        when(evaluationPort.findState(RECORD_ID)).thenReturn(Optional.of(new EvaluationState(
                UUID.randomUUID(), "completed", new BigDecimal("90.0"), null, null, NOW)));

        TrainingRecordView view = service.get(student, RECORD_ID);

        assertThat(record.status()).isEqualTo(TrainingRecordStatus.EVALUATED);
        assertThat(view.status()).isEqualTo("evaluated");
        assertThat(view.evaluationStatus()).isEqualTo("completed");
        assertThat(view.reportAvailable()).isTrue();
        verify(recordRepository).save(record);
        verify(classroomPort).updateStatus(SESSION_ID, "evaluated", null, null);
    }

    @Test
    void getRejectsForeignDeletedAndExpiredRecords() {
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(student, RECORD_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);

        when(clock.now()).thenReturn(NOW);
        when(recordRepository.findById(RECORD_ID))
                .thenReturn(Optional.of(record(RECORD_ID, SESSION_ID, null,
                        TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600))));
        assertThatThrownBy(() -> service.get(student, RECORD_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);

        TrainingRecord foreign = TrainingRecord.rehydrate(RECORD_ID, SESSION_ID,
                UUID.randomUUID(), null, null, NOW.minusSeconds(60), NOW.plusSeconds(3600),
                TrainingRecordStatus.SELECTED, null, NOW, NOW);
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.of(foreign));
        assertThatThrownBy(() -> service.get(student, RECORD_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.FORBIDDEN);

        TrainingRecord deleted = record(RECORD_ID, SESSION_ID, null,
                TrainingRecordStatus.DELETED, NOW.plusSeconds(3600));
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.of(deleted));
        assertThatThrownBy(() -> service.get(student, RECORD_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);

        TrainingRecord expired = record(RECORD_ID, SESSION_ID, null,
                TrainingRecordStatus.SELECTED, NOW.minusSeconds(1));
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> service.get(student, RECORD_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.RESOURCE_NOT_FOUND);
    }

    @Test
    void deleteMarksRecordDeletedAndPublishesCleanupEvent() {
        TrainingRecord record = record(RECORD_ID, SESSION_ID, null,
                TrainingRecordStatus.SELECTED, NOW.plusSeconds(3600));
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.of(record));
        when(clock.now()).thenReturn(NOW);

        service.delete(student, RECORD_ID);

        assertThat(record.status()).isEqualTo(TrainingRecordStatus.DELETED);
        verify(recordRepository).save(record);
        verify(eventPublisher).publishEvent(new TrainingRecordCleanupRequestedEvent(RECORD_ID));
    }

    private SelectTrainingRecordCommand command() {
        return new SelectTrainingRecordCommand(SESSION_ID);
    }

    private ClassroomSession session(UUID sessionId, UUID studentId, String status) {
        return new ClassroomSession(sessionId, studentId, COURSE_ID, status, NOW, null, null,
                NOW);
    }

    private TrainingRecord record(UUID id, UUID sessionId, UUID templateId,
            TrainingRecordStatus status, Instant expiresAt) {
        TrainingRecord record = TrainingRecord.create(id, sessionId, STUDENT_ID, templateId,
                null, NOW.minusSeconds(60), expiresAt);
        if (status == TrainingRecordStatus.DELETED) {
            record.markDeleted(NOW);
        }
        return record;
    }

    private TrainingSessionMeta meta(UUID sessionId, UUID templateId) {
        return new TrainingSessionMeta(sessionId, templateId, null,
                TrainingLevel.PROGRESSIVE,
                configFactory.free(TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", null, null),
                NOW);
    }
}
