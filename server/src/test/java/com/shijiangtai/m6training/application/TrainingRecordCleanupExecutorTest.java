package com.shijiangtai.m6training.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m3classroom.application.port.MaterialObjectStorage;
import com.shijiangtai.m3classroom.application.port.RecordingObjectStorage;
import com.shijiangtai.m6training.domain.TrainingDefaults;
import com.shijiangtai.m6training.domain.TrainingDuration;
import com.shijiangtai.m6training.domain.TrainingEffectiveConfig;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingRecord;
import com.shijiangtai.m6training.domain.TrainingRecordRepository;
import com.shijiangtai.m6training.domain.TrainingRecordStatus;
import com.shijiangtai.m6training.domain.TrainingReferenceMaterial;
import com.shijiangtai.m6training.domain.TrainingSessionMeta;
import com.shijiangtai.m6training.domain.TrainingSessionMetaRepository;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort;
import com.shijiangtai.m6training.domain.port.TrainingEvaluationPort;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TrainingRecordCleanupExecutorTest {

    private static final UUID RECORD_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TEMPLATE_ID = UUID.randomUUID();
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
    private RecordingObjectStorage recordingStorage;
    @Mock
    private MaterialObjectStorage materialStorage;

    @InjectMocks
    private TrainingRecordCleanupExecutor executor;

    @Test
    void ignoresMissingRecord() {
        when(recordRepository.findById(RECORD_ID)).thenReturn(Optional.empty());

        executor.cleanupRecord(RECORD_ID);

        verifyNoInteractions(sessionMetaRepository, classroomPort, evaluationPort,
                recordingStorage, materialStorage);
    }

    @Test
    void ignoresRecordThatIsNotDeletedOrExpired() {
        when(recordRepository.findById(RECORD_ID))
                .thenReturn(Optional.of(record(TrainingRecordStatus.SELECTED, null)));

        executor.cleanupRecord(RECORD_ID);

        verifyNoInteractions(sessionMetaRepository, classroomPort, evaluationPort,
                recordingStorage, materialStorage);
    }

    @Test
    void cleansDeletedFreeRecordAndItsObjects() {
        TrainingReferenceMaterial material = reference("training-materials/handout.pdf");
        when(recordRepository.findById(RECORD_ID))
                .thenReturn(Optional.of(record(TrainingRecordStatus.DELETED, null)));
        when(classroomPort.recordingObjectKeys(SESSION_ID))
                .thenReturn(List.of("recordings/1.webm", "recordings/2.webm"));
        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(null, material)));

        executor.cleanupRecord(RECORD_ID);

        verify(recordingStorage).delete("recordings/1.webm");
        verify(recordingStorage).delete("recordings/2.webm");
        verify(materialStorage).delete("training-materials/handout.pdf");
        verify(evaluationPort).deleteByRecord(RECORD_ID);
        verify(classroomPort).delete(SESSION_ID);
    }

    @Test
    void skipsFreeMaterialWhenRecordBelongsToTemplate() {
        TrainingReferenceMaterial material = reference("training-materials/handout.pdf");
        when(recordRepository.findById(RECORD_ID))
                .thenReturn(Optional.of(record(TrainingRecordStatus.DELETED, TEMPLATE_ID)));
        when(classroomPort.recordingObjectKeys(SESSION_ID)).thenReturn(List.of());
        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(TEMPLATE_ID, material)));

        executor.cleanupRecord(RECORD_ID);

        verify(materialStorage, never()).delete(any());
        verify(evaluationPort).deleteByRecord(RECORD_ID);
        verify(classroomPort).delete(SESSION_ID);
    }

    @Test
    void skipsMaterialOutsideFreeMaterialPrefix() {
        TrainingReferenceMaterial material = reference("other/handout.pdf");
        when(recordRepository.findById(RECORD_ID))
                .thenReturn(Optional.of(record(TrainingRecordStatus.DELETED, null)));
        when(classroomPort.recordingObjectKeys(SESSION_ID)).thenReturn(List.of());
        when(sessionMetaRepository.findBySessionId(SESSION_ID))
                .thenReturn(Optional.of(meta(null, material)));

        executor.cleanupRecord(RECORD_ID);

        verify(materialStorage, never()).delete(any());
    }

    @Test
    void cleansExpiredRecord() {
        when(recordRepository.findById(RECORD_ID))
                .thenReturn(Optional.of(record(TrainingRecordStatus.EXPIRED, null)));
        when(classroomPort.recordingObjectKeys(SESSION_ID)).thenReturn(List.of());
        when(sessionMetaRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.empty());

        executor.cleanupRecord(RECORD_ID);

        verify(evaluationPort).deleteByRecord(RECORD_ID);
        verify(classroomPort).delete(SESSION_ID);
    }

    private TrainingRecord record(TrainingRecordStatus status, UUID templateId) {
        TrainingRecord record = TrainingRecord.create(RECORD_ID, SESSION_ID, UUID.randomUUID(),
                templateId, null, NOW.minusSeconds(3600), NOW.plusSeconds(3600));
        if (status == TrainingRecordStatus.DELETED) {
            record.markDeleted(NOW);
        } else if (status == TrainingRecordStatus.EXPIRED) {
            record.markExpired(NOW);
        }
        return record;
    }

    private TrainingSessionMeta meta(UUID templateId, TrainingReferenceMaterial material) {
        TrainingEffectiveConfig config = new TrainingEffectiveConfig(2, templateId, null,
                TrainingLevel.PROGRESSIVE, COURSE_ID, "课题", new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), TrainingDefaults.defaultVirtualStudents(), material);
        return new TrainingSessionMeta(SESSION_ID, templateId, null,
                TrainingLevel.PROGRESSIVE, config, NOW);
    }

    private TrainingReferenceMaterial reference(String objectKey) {
        return new TrainingReferenceMaterial("handout.pdf", objectKey, "application/pdf", 10,
                "正文", 2);
    }
}
