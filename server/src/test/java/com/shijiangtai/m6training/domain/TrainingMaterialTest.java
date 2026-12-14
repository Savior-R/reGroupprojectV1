package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingMaterialTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID TEMPLATE = UUID.randomUUID();
    private static final Instant NOW = TrainingTestData.NOW;

    @Test
    void createComputesCharCountAndDefaultsMime() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, null, "abcdef", null);

        assertThat(material.id()).isEqualTo(ID);
        assertThat(material.ownerAccountId()).isEqualTo(OWNER);
        assertThat(material.usage()).isEqualTo(TrainingMaterialUsage.TEMPLATE);
        assertThat(material.templateId()).isNull();
        assertThat(material.filename()).isEqualTo("file.pdf");
        assertThat(material.mime()).isEqualTo("application/octet-stream");
        assertThat(material.size()).isEqualTo(10);
        assertThat(material.objectKey()).isEqualTo("object-key");
        assertThat(material.parsedText()).isEqualTo("abcdef");
        assertThat(material.charCount()).isEqualTo(6);
        assertThat(material.preview()).isEqualTo("abcdef");
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.UPLOADED);
        assertThat(material.createdAt()).isEqualTo(NOW);
    }

    @Test
    void createHandlesMissingParsedText() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, "text/plain",
                null, null);

        assertThat(material.charCount()).isZero();
        assertThat(material.preview()).isEmpty();
    }

    @Test
    void createRejectsEmptyAndOversizedMaterial() {
        assertThatThrownBy(() -> material(TrainingMaterialUsage.TEMPLATE, 0, null, "x", null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_TYPE_UNSUPPORTED);
        assertThatThrownBy(() -> material(TrainingMaterialUsage.TEMPLATE,
                TrainingMaterial.MAX_SIZE_BYTES + 1, null, "x", null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_TOO_LARGE);
    }

    @Test
    void freeSessionMaterialRequiresExpiry() {
        assertThatThrownBy(() -> material(TrainingMaterialUsage.FREE_SESSION, 10, null, "x", null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
    }

    @Test
    void attachToMarksAttachedAndClearsExpiry() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x",
                NOW.plusSeconds(60));

        material.attachTo(TEMPLATE);

        assertThat(material.templateId()).isEqualTo(TEMPLATE);
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.ATTACHED);
        assertThat(material.expiresAt()).isNull();
    }

    @Test
    void freeSessionMaterialCannotAttachToTemplate() {
        TrainingMaterial material = material(TrainingMaterialUsage.FREE_SESSION, 10, null, "x",
                NOW.plusSeconds(60));

        assertThatThrownBy(() -> material.attachTo(TEMPLATE))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);
    }

    @Test
    void markUsedOnlyTransitionsFromUploaded() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x", null);

        material.markUsed();
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.USED);

        material.markUsed();
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.USED);
    }

    @Test
    void markDeletedAlwaysApplies() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x", null);
        material.markUsed();

        material.markDeleted();

        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.DELETED);
    }

    @Test
    void markExpiredOnlyTransitionsFromUploaded() {
        TrainingMaterial uploaded = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x", null);
        uploaded.markExpired();
        assertThat(uploaded.status()).isEqualTo(TrainingMaterialStatus.EXPIRED);

        TrainingMaterial used = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x", null);
        used.markUsed();
        used.markExpired();
        assertThat(used.status()).isEqualTo(TrainingMaterialStatus.USED);
    }

    @Test
    void usableAtRequiresUploadedStatusAndFutureExpiry() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x",
                NOW.plusSeconds(60));

        assertThat(material.usableAt(NOW)).isTrue();
        assertThat(material.usableAt(NOW.plusSeconds(61))).isFalse();

        material.markUsed();
        assertThat(material.usableAt(NOW)).isFalse();

        TrainingMaterial noExpiry = material(TrainingMaterialUsage.TEMPLATE, 10, null, "x", null);
        assertThat(noExpiry.usableAt(NOW)).isFalse();
    }

    @Test
    void previewTruncatesAtConfiguredLength() {
        TrainingMaterial material = material(TrainingMaterialUsage.TEMPLATE, 10, null,
                "a".repeat(TrainingMaterial.PREVIEW_LENGTH + 50), null);

        assertThat(material.preview()).hasSize(TrainingMaterial.PREVIEW_LENGTH);
    }

    @Test
    void rehydratePreservesState() {
        TrainingMaterial material = TrainingMaterial.rehydrate(ID, OWNER,
                TrainingMaterialUsage.FREE_SESSION, null, "file.pdf", "text/plain", 12,
                "object-key", "text", 4, TrainingMaterialStatus.USED, NOW.plusSeconds(60), NOW);

        assertThat(material.usage()).isEqualTo(TrainingMaterialUsage.FREE_SESSION);
        assertThat(material.charCount()).isEqualTo(4);
        assertThat(material.status()).isEqualTo(TrainingMaterialStatus.USED);
        assertThat(material.expiresAt()).isEqualTo(NOW.plusSeconds(60));
    }

    private TrainingMaterial material(TrainingMaterialUsage usage, long size, String mime,
            String parsedText, Instant expiresAt) {
        return TrainingMaterial.create(ID, OWNER, usage, "file.pdf", mime, size,
                "object-key", parsedText, NOW, expiresAt);
    }
}
