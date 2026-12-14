package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m3classroom.application.port.MaterialObjectStorage;
import com.shijiangtai.m6training.application.event.TrainingRecordCleanupRequestedEvent;
import com.shijiangtai.m6training.domain.TrainingMaterial;
import com.shijiangtai.m6training.domain.TrainingMaterialRepository;
import com.shijiangtai.m6training.domain.TrainingMaterialStatus;
import com.shijiangtai.m6training.domain.TrainingMaterialUsage;
import com.shijiangtai.m6training.domain.TrainingRecord;
import com.shijiangtai.m6training.domain.TrainingRecordRepository;
import com.shijiangtai.m6training.domain.TrainingRecordStatus;
import com.shijiangtai.shared.application.ClockProvider;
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
class TrainingCleanupServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingRecordRepository recordRepository;
    @Mock
    private TrainingMaterialRepository materialRepository;
    @Mock
    private TrainingRecordCleanupExecutor cleanupExecutor;
    @Mock
    private MaterialObjectStorage materialStorage;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private ClockProvider clock;

    @InjectMocks
    private TrainingCleanupServiceImpl service;

    @Test
    void expireDueRecordsMarksExpiredAndPublishesCleanupEvent() {
        TrainingRecord record = record();
        when(clock.now()).thenReturn(NOW);
        when(recordRepository.listActiveExpired(NOW, 100)).thenReturn(List.of(record));

        service.expireDueRecords();

        assertThat(record.status()).isEqualTo(TrainingRecordStatus.EXPIRED);
        verify(recordRepository).save(record);
        verify(eventPublisher).publishEvent(new TrainingRecordCleanupRequestedEvent(record.id()));
    }

    @Test
    void cleanupPendingRecordsRetriesFailuresInsteadOfAborting() {
        TrainingRecord first = record();
        TrainingRecord second = record();
        when(recordRepository.listPendingDeletion(100)).thenReturn(List.of(first, second));
        doThrow(new RuntimeException("minio unavailable"))
                .when(cleanupExecutor).cleanupRecord(first.id());

        assertThatCode(service::cleanupPendingRecords).doesNotThrowAnyException();

        verify(cleanupExecutor).cleanupRecord(first.id());
        verify(cleanupExecutor).cleanupRecord(second.id());
    }

    @Test
    void expireUnusedMaterialsDeletesObjectsAndMarksExpired() {
        TrainingMaterial material = material();
        when(clock.now()).thenReturn(NOW);
        when(materialRepository.listExpiredUploaded(NOW, 100)).thenReturn(List.of(material));

        service.expireUnusedMaterials();

        verify(materialStorage).delete(material.objectKey());
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.EXPIRED);
        verify(materialRepository).save(material);
    }

    @Test
    void expireUnusedMaterialsLeavesStatusWhenStorageDeleteFails() {
        TrainingMaterial material = material();
        when(clock.now()).thenReturn(NOW);
        when(materialRepository.listExpiredUploaded(NOW, 100)).thenReturn(List.of(material));
        doThrow(new RuntimeException("minio unavailable"))
                .when(materialStorage).delete(material.objectKey());

        service.expireUnusedMaterials();

        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.UPLOADED);
        verify(materialRepository, never()).save(any());
    }

    private TrainingRecord record() {
        return TrainingRecord.create(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, NOW.minusSeconds(3600), NOW.minusSeconds(1));
    }

    private TrainingMaterial material() {
        return TrainingMaterial.create(UUID.randomUUID(), UUID.randomUUID(),
                TrainingMaterialUsage.TEMPLATE, "handout.pdf", "application/pdf", 10,
                "training-materials/handout.pdf", "正文", NOW.minusSeconds(7200),
                NOW.minusSeconds(1));
    }
}
