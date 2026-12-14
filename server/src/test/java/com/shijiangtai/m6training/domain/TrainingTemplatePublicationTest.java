package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingTemplatePublicationTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID TEMPLATE = UUID.randomUUID();
    private static final UUID COURSE = UUID.randomUUID();
    private static final UUID CREATOR = UUID.randomUUID();
    private static final Instant NOW = TrainingTestData.NOW;

    @Test
    void publishStartsPublished() {
        TrainingTemplatePublication publication = TrainingTemplatePublication.publish(
                ID, TEMPLATE, COURSE, CREATOR, NOW);

        assertThat(publication.id()).isEqualTo(ID);
        assertThat(publication.templateId()).isEqualTo(TEMPLATE);
        assertThat(publication.courseId()).isEqualTo(COURSE);
        assertThat(publication.createdBy()).isEqualTo(CREATOR);
        assertThat(publication.status()).isEqualTo(TrainingPublicationStatus.PUBLISHED);
        assertThat(publication.publishedAt()).isEqualTo(NOW);
        assertThat(publication.unpublishedAt()).isNull();
        assertThat(publication.unpublishReason()).isNull();
        assertThat(publication.createdAt()).isEqualTo(NOW);
        assertThat(publication.updatedAt()).isEqualTo(NOW);
        assertThat(publication.isPublished()).isTrue();
    }

    @Test
    void unpublishRecordsReasonAndTime() {
        TrainingTemplatePublication publication = published();

        publication.unpublish(TrainingUnpublishReason.COURSE_ARCHIVED, TrainingTestData.LATER);

        assertThat(publication.status()).isEqualTo(TrainingPublicationStatus.UNPUBLISHED);
        assertThat(publication.unpublishedAt()).isEqualTo(TrainingTestData.LATER);
        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.COURSE_ARCHIVED);
        assertThat(publication.updatedAt()).isEqualTo(TrainingTestData.LATER);
        assertThat(publication.isPublished()).isFalse();
    }

    @Test
    void unpublishIsIdempotent() {
        TrainingTemplatePublication publication = published();
        publication.unpublish(TrainingUnpublishReason.MANUAL, TrainingTestData.LATER);

        publication.unpublish(TrainingUnpublishReason.TEMPLATE_DELETED,
                TrainingTestData.LATER.plusSeconds(60));

        assertThat(publication.unpublishedAt()).isEqualTo(TrainingTestData.LATER);
        assertThat(publication.unpublishReason()).isEqualTo(TrainingUnpublishReason.MANUAL);
    }

    @Test
    void rehydratePreservesState() {
        TrainingTemplatePublication publication = TrainingTemplatePublication.rehydrate(
                ID, TEMPLATE, COURSE, TrainingPublicationStatus.UNPUBLISHED,
                NOW, TrainingTestData.LATER, TrainingUnpublishReason.TEACHER_REMOVED,
                CREATOR, NOW, TrainingTestData.LATER);

        assertThat(publication.status()).isEqualTo(TrainingPublicationStatus.UNPUBLISHED);
        assertThat(publication.unpublishedAt()).isEqualTo(TrainingTestData.LATER);
        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.TEACHER_REMOVED);
    }

    private TrainingTemplatePublication published() {
        return TrainingTemplatePublication.publish(ID, TEMPLATE, COURSE, CREATOR, NOW);
    }
}
