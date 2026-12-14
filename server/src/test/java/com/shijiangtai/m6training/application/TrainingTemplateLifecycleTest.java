package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m3classroom.application.port.MaterialObjectStorage;
import com.shijiangtai.m6training.application.event.TrainingRecordCleanupRequestedEvent;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingDefaults;
import com.shijiangtai.m6training.domain.TrainingDuration;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingMaterial;
import com.shijiangtai.m6training.domain.TrainingMaterialRepository;
import com.shijiangtai.m6training.domain.TrainingMaterialUsage;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingRecord;
import com.shijiangtai.m6training.domain.TrainingRecordRepository;
import com.shijiangtai.m6training.domain.TrainingRecordStatus;
import com.shijiangtai.m6training.domain.TrainingSessionMetaRepository;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplatePublication;
import com.shijiangtai.m6training.domain.TrainingTemplatePublicationRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateStatus;
import com.shijiangtai.m6training.domain.TrainingUnpublishReason;
import com.shijiangtai.m6training.domain.port.TrainingClassroomPort;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class TrainingTemplateLifecycleTest {

    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingTemplateRepository templateRepository;
    @Mock
    private TrainingTemplatePublicationRepository publicationRepository;
    @Mock
    private TrainingSessionMetaRepository sessionMetaRepository;
    @Mock
    private TrainingRecordRepository recordRepository;
    @Mock
    private TrainingMaterialRepository materialRepository;
    @Mock
    private TrainingClassroomPort classroomPort;
    @Mock
    private MaterialObjectStorage materialStorage;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private TrainingTemplateLifecycle lifecycle;

    @Test
    void unpublishAllUnpublishesAndCancelsPreparingSessions() {
        TrainingTemplatePublication publication = TrainingTemplatePublication.publish(
                UUID.randomUUID(), TEMPLATE_ID, UUID.randomUUID(), UUID.randomUUID(), NOW);
        when(publicationRepository.listPublishedByTemplate(TEMPLATE_ID))
                .thenReturn(List.of(publication));
        when(sessionMetaRepository.listPreparingSessionIdsByTemplate(TEMPLATE_ID))
                .thenReturn(List.of(SESSION_ID));

        lifecycle.unpublishAll(TEMPLATE_ID, TrainingUnpublishReason.MANUAL, NOW);

        assertThat(publication.status()).isEqualTo(
                com.shijiangtai.m6training.domain.TrainingPublicationStatus.UNPUBLISHED);
        assertThat(publication.unpublishReason()).isEqualTo(TrainingUnpublishReason.MANUAL);
        verify(publicationRepository).save(publication);
        verify(classroomPort).updateStatus(SESSION_ID, "cancelled", NOW, null);
    }

    @Test
    void archiveAndCleanSoftDeletesActiveRecordsAndMaterials() {
        TrainingTemplate template = template();
        TrainingRecord active = record(TrainingRecordStatus.SELECTED);
        TrainingRecord deleted = record(TrainingRecordStatus.DELETED);
        TrainingMaterial material = attachedMaterial();
        when(publicationRepository.listPublishedByTemplate(template.id())).thenReturn(List.of());
        when(sessionMetaRepository.listPreparingSessionIdsByTemplate(template.id()))
                .thenReturn(List.of());
        when(recordRepository.listByTemplate(template.id()))
                .thenReturn(List.of(active, deleted));
        when(materialRepository.listAttachedByTemplate(template.id()))
                .thenReturn(List.of(material));

        lifecycle.archiveAndClean(template, NOW);

        assertThat(template.status()).isEqualTo(TrainingTemplateStatus.ARCHIVED);
        assertThat(active.status()).isEqualTo(TrainingRecordStatus.DELETED);
        assertThat(deleted.status()).isEqualTo(TrainingRecordStatus.DELETED);
        assertThat(material.status()).isEqualTo(
                com.shijiangtai.m6training.domain.TrainingMaterialStatus.DELETED);
        verify(templateRepository).save(template);
        verify(recordRepository, times(1)).save(any(TrainingRecord.class));
        verify(eventPublisher, times(2)).publishEvent(any(TrainingRecordCleanupRequestedEvent.class));
        verify(materialStorage).delete(material.objectKey());
        verify(materialRepository).save(material);
    }

    @Test
    void archiveAndCleanContinuesWhenMaterialDeleteFails() {
        TrainingTemplate template = template();
        TrainingMaterial material = attachedMaterial();
        when(publicationRepository.listPublishedByTemplate(template.id())).thenReturn(List.of());
        when(sessionMetaRepository.listPreparingSessionIdsByTemplate(template.id()))
                .thenReturn(List.of());
        when(recordRepository.listByTemplate(template.id())).thenReturn(List.of());
        when(materialRepository.listAttachedByTemplate(template.id()))
                .thenReturn(List.of(material));
        doThrow(new RuntimeException("minio unavailable"))
                .when(materialStorage).delete(material.objectKey());

        lifecycle.archiveAndClean(template, NOW);

        assertThat(material.status()).isEqualTo(
                com.shijiangtai.m6training.domain.TrainingMaterialStatus.DELETED);
        verify(materialRepository).save(material);
    }

    private TrainingTemplate template() {
        return TrainingTemplate.createManual(TEMPLATE_ID, UUID.randomUUID(), UUID.randomUUID(),
                TrainingOwnerRole.TEACHER, "模板", TrainingLevel.PROGRESSIVE, config(), NOW);
    }

    private TrainingConfigSnapshot config() {
        return TrainingConfigSnapshot.of(TrainingLevel.PROGRESSIVE, "课题", null,
                new TrainingDuration(600, 1200), TrainingDefaults.weights(),
                TrainingDefaults.defaultVirtualStudents(), null);
    }

    private TrainingRecord record(TrainingRecordStatus status) {
        TrainingRecord record = TrainingRecord.create(UUID.randomUUID(), SESSION_ID,
                UUID.randomUUID(), TEMPLATE_ID, null, NOW, NOW.plusSeconds(3600));
        if (status == TrainingRecordStatus.DELETED) {
            record.markDeleted(NOW);
        }
        return record;
    }

    private TrainingMaterial attachedMaterial() {
        TrainingMaterial material = TrainingMaterial.create(UUID.randomUUID(), UUID.randomUUID(),
                TrainingMaterialUsage.TEMPLATE, "handout.pdf", "application/pdf", 10,
                "training-materials/handout.pdf", "正文", NOW, null);
        material.attachTo(TEMPLATE_ID);
        return material;
    }
}
