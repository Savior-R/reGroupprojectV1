package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TrainingStatusTest {

    @Test
    void trainingSessionStatusRoundTrips() {
        for (TrainingSessionStatus status : TrainingSessionStatus.values()) {
            assertThat(TrainingSessionStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        assertThatThrownBy(() -> TrainingSessionStatus.fromWire("unknown"))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
    }

    @Test
    void trainingRecordStatusRoundTripsAndReportsActive() {
        for (TrainingRecordStatus status : TrainingRecordStatus.values()) {
            assertThat(TrainingRecordStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        assertThat(TrainingRecordStatus.SELECTED.active()).isTrue();
        assertThat(TrainingRecordStatus.EVALUATED.active()).isTrue();
        assertThat(TrainingRecordStatus.DELETED.active()).isFalse();
        assertThat(TrainingRecordStatus.EXPIRED.active()).isFalse();
        assertThatThrownBy(() -> TrainingRecordStatus.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void trainingMaterialStatusRoundTrips() {
        for (TrainingMaterialStatus status : TrainingMaterialStatus.values()) {
            assertThat(TrainingMaterialStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        assertThatThrownBy(() -> TrainingMaterialStatus.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void trainingLevelRoundTrips() {
        for (TrainingLevel level : TrainingLevel.values()) {
            assertThat(TrainingLevel.fromWire(level.wireValue())).isEqualTo(level);
        }
        assertThatThrownBy(() -> TrainingLevel.fromWire("unknown"))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
    }

    @Test
    void otherEnumsRoundTripAndRejectUnknownValues() {
        for (TrainingUnpublishReason reason : TrainingUnpublishReason.values()) {
            assertThat(TrainingUnpublishReason.fromWire(reason.wireValue())).isEqualTo(reason);
        }
        for (TrainingPublicationStatus status : TrainingPublicationStatus.values()) {
            assertThat(TrainingPublicationStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (TrainingMaterialUsage usage : TrainingMaterialUsage.values()) {
            assertThat(TrainingMaterialUsage.fromWire(usage.wireValue())).isEqualTo(usage);
        }
        for (TrainingOwnerRole role : TrainingOwnerRole.values()) {
            assertThat(TrainingOwnerRole.fromWire(role.wireValue())).isEqualTo(role);
        }
        for (TrainingTemplateStatus status : TrainingTemplateStatus.values()) {
            assertThat(TrainingTemplateStatus.fromWire(status.wireValue())).isEqualTo(status);
        }
        for (TrainingTemplateSourceType type : TrainingTemplateSourceType.values()) {
            assertThat(TrainingTemplateSourceType.fromWire(type.wireValue())).isEqualTo(type);
        }

        assertThatThrownBy(() -> TrainingUnpublishReason.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> TrainingPublicationStatus.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> TrainingMaterialUsage.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> TrainingOwnerRole.fromWire("unknown"))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_TEMPLATE_INVALID);
        assertThatThrownBy(() -> TrainingTemplateStatus.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> TrainingTemplateSourceType.fromWire("unknown"))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void errorCodesExposeHttpStatus() {
        assertThat(TrainingError.TRAINING_TEMPLATE_NOT_FOUND.httpStatus()).isEqualTo(404);
        assertThat(TrainingError.VALIDATION_ERROR.httpStatus()).isEqualTo(400);
        assertThat(TrainingError.ROLE_NOT_ALLOWED.httpStatus()).isEqualTo(403);
        assertThat(TrainingError.INTERNAL_ERROR.httpStatus()).isEqualTo(500);
        assertThat(TrainingError.SERVICE_UNAVAILABLE.httpStatus()).isEqualTo(503);
    }

    @Test
    void exceptionKeepsErrorAndDetails() {
        TrainingException withDetails = new TrainingException(
                TrainingError.VALIDATION_ERROR, "bad", java.util.Map.of("field", "name"));
        TrainingException withoutDetails = new TrainingException(
                TrainingError.INTERNAL_ERROR, "boom");

        assertThat(withDetails.error()).isEqualTo(TrainingError.VALIDATION_ERROR);
        assertThat(withDetails.details()).containsEntry("field", "name");
        assertThat(withoutDetails.details()).isEmpty();
    }
}
