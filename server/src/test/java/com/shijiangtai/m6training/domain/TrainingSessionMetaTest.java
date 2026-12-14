package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrainingSessionMetaTest {

    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID PUBLICATION_ID = UUID.randomUUID();

    @Test
    void keepsSessionMetadata() {
        TrainingEffectiveConfig config = config();
        TrainingSessionMeta meta = new TrainingSessionMeta(
                TrainingTestData.SESSION_ID, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, config, TrainingTestData.NOW);

        assertThat(meta.sessionId()).isEqualTo(TrainingTestData.SESSION_ID);
        assertThat(meta.templateId()).isEqualTo(TEMPLATE_ID);
        assertThat(meta.publicationId()).isEqualTo(PUBLICATION_ID);
        assertThat(meta.trainingLevel()).isEqualTo(TrainingLevel.PROGRESSIVE);
        assertThat(meta.effectiveConfig()).isSameAs(config);
        assertThat(meta.createdAt()).isEqualTo(TrainingTestData.NOW);
    }

    @Test
    void rejectsPublicationWithoutTemplate() {
        assertThatThrownBy(() -> new TrainingSessionMeta(
                TrainingTestData.SESSION_ID, null, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, config(), TrainingTestData.NOW))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.INTERNAL_ERROR);
    }

    @Test
    void rejectsMissingRequiredFields() {
        assertThatThrownBy(() -> new TrainingSessionMeta(null, TEMPLATE_ID, null,
                TrainingLevel.PROGRESSIVE, config(), TrainingTestData.NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TrainingSessionMeta(TrainingTestData.SESSION_ID,
                TEMPLATE_ID, null, null, config(), TrainingTestData.NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TrainingSessionMeta(TrainingTestData.SESSION_ID,
                TEMPLATE_ID, null, TrainingLevel.PROGRESSIVE, null, TrainingTestData.NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TrainingSessionMeta(TrainingTestData.SESSION_ID,
                TEMPLATE_ID, null, TrainingLevel.PROGRESSIVE, config(), null))
                .isInstanceOf(NullPointerException.class);
    }

    private TrainingEffectiveConfig config() {
        return new TrainingEffectiveConfig(2, TEMPLATE_ID, PUBLICATION_ID,
                TrainingLevel.PROGRESSIVE, TrainingTestData.COURSE_ID, "课题",
                new TrainingDuration(600, 1200), TrainingDefaults.weights(),
                List.of(TrainingTestData.student("甲", 1)), null);
    }
}
