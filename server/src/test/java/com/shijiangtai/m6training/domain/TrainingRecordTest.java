package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingRecordTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID SESSION = UUID.randomUUID();
    private static final UUID STUDENT = UUID.randomUUID();
    private static final UUID TEMPLATE = UUID.randomUUID();
    private static final UUID PUBLICATION = UUID.randomUUID();
    private static final Instant NOW = TrainingTestData.NOW;
    private static final Instant EXPIRES = NOW.plusSeconds(3600);

    @Test
    void createStartsSelectedWithTimestamps() {
        TrainingRecord record = record();

        assertThat(record.id()).isEqualTo(ID);
        assertThat(record.trainingSessionId()).isEqualTo(SESSION);
        assertThat(record.studentAccountId()).isEqualTo(STUDENT);
        assertThat(record.templateId()).isEqualTo(TEMPLATE);
        assertThat(record.publicationId()).isEqualTo(PUBLICATION);
        assertThat(record.selectedAt()).isEqualTo(NOW);
        assertThat(record.expiresAt()).isEqualTo(EXPIRES);
        assertThat(record.status()).isEqualTo(TrainingRecordStatus.SELECTED);
        assertThat(record.createdAt()).isEqualTo(NOW);
        assertThat(record.updatedAt()).isEqualTo(NOW);
        assertThat(record.deletedAt()).isNull();
    }

    @Test
    void createRejectsExpiryNotAfterSelection() {
        assertThatThrownBy(() -> TrainingRecord.create(ID, SESSION, STUDENT, TEMPLATE,
                PUBLICATION, NOW, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void markEvaluatedOnlyTransitionsFromSelected() {
        TrainingRecord record = record();

        record.markEvaluated(NOW.plusSeconds(10));
        assertThat(record.status()).isEqualTo(TrainingRecordStatus.EVALUATED);
        assertThat(record.updatedAt()).isEqualTo(NOW.plusSeconds(10));

        record.markDeleted(NOW.plusSeconds(20));
        record.markEvaluated(NOW.plusSeconds(30));
        assertThat(record.status()).isEqualTo(TrainingRecordStatus.DELETED);
    }

    @Test
    void markDeletedIsIdempotent() {
        TrainingRecord record = record();

        record.markDeleted(NOW.plusSeconds(10));
        record.markDeleted(NOW.plusSeconds(20));

        assertThat(record.status()).isEqualTo(TrainingRecordStatus.DELETED);
        assertThat(record.deletedAt()).isEqualTo(NOW.plusSeconds(10));
        assertThat(record.updatedAt()).isEqualTo(NOW.plusSeconds(10));
    }

    @Test
    void markExpiredOnlyTransitionsFromActiveStatus() {
        TrainingRecord record = record();
        record.markExpired(NOW.plusSeconds(10));
        assertThat(record.status()).isEqualTo(TrainingRecordStatus.EXPIRED);

        TrainingRecord deleted = record();
        deleted.markDeleted(NOW.plusSeconds(10));
        deleted.markExpired(NOW.plusSeconds(20));
        assertThat(deleted.status()).isEqualTo(TrainingRecordStatus.DELETED);
    }

    @Test
    void activeAtAndEffectiveStatusRespectExpiry() {
        TrainingRecord record = record();

        assertThat(record.activeAt(NOW)).isTrue();
        assertThat(record.activeAt(EXPIRES)).isFalse();
        assertThat(record.effectiveStatus(NOW)).isEqualTo(TrainingRecordStatus.SELECTED);
        assertThat(record.effectiveStatus(EXPIRES)).isEqualTo(TrainingRecordStatus.EXPIRED);

        record.markEvaluated(NOW.plusSeconds(10));
        assertThat(record.activeAt(NOW)).isTrue();
        assertThat(record.effectiveStatus(NOW)).isEqualTo(TrainingRecordStatus.EVALUATED);

        record.markDeleted(NOW.plusSeconds(20));
        assertThat(record.activeAt(NOW)).isFalse();
        assertThat(record.effectiveStatus(NOW)).isEqualTo(TrainingRecordStatus.DELETED);
    }

    @Test
    void rehydratePreservesState() {
        TrainingRecord record = TrainingRecord.rehydrate(ID, SESSION, STUDENT, TEMPLATE,
                PUBLICATION, NOW, EXPIRES, TrainingRecordStatus.EXPIRED, NOW.plusSeconds(5),
                NOW, NOW.plusSeconds(5));

        assertThat(record.status()).isEqualTo(TrainingRecordStatus.EXPIRED);
        assertThat(record.deletedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(record.updatedAt()).isEqualTo(NOW.plusSeconds(5));
    }

    private TrainingRecord record() {
        return TrainingRecord.create(ID, SESSION, STUDENT, TEMPLATE, PUBLICATION, NOW, EXPIRES);
    }
}
