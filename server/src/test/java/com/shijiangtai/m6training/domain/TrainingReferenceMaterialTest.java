package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TrainingReferenceMaterialTest {

    @Test
    void trimsKeysAndComputesCharCount() {
        TrainingReferenceMaterial material = new TrainingReferenceMaterial(
                "  handout.pdf  ", "  materials/handout.pdf  ", "application/pdf",
                1024, "正文内容", 0);

        assertThat(material.filename()).isEqualTo("handout.pdf");
        assertThat(material.objectKey()).isEqualTo("materials/handout.pdf");
        assertThat(material.charCount()).isEqualTo(4);
    }

    @Test
    void rejectsMissingFilenameOrObjectKey() {
        assertThatThrownBy(() -> material("  ", "key", "text", 1))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
        assertThatThrownBy(() -> material("file.pdf", "  ", "text", 1))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
    }

    @Test
    void rejectsInvalidSizeAndMissingParsedText() {
        assertThatThrownBy(() -> material("file.pdf", "key", "text", 0))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
        assertThatThrownBy(() -> material("file.pdf", "key", "  ", 1))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_SOURCE_INVALID);
    }

    private TrainingReferenceMaterial material(String filename, String objectKey,
            String parsedText, long size) {
        return new TrainingReferenceMaterial(filename, objectKey, "text/plain", size,
                parsedText, 0);
    }
}
