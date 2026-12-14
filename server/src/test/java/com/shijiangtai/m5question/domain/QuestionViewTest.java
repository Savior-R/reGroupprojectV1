package com.shijiangtai.m5question.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QuestionViewTest {

    @Test
    void mapsQuestionAndReportsEnabledState() {
        UUID questionId = UUID.randomUUID();
        UUID schoolId = UUID.randomUUID();
        UUID categoryId = UUID.randomUUID();
        UUID creator = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        Question question = Question.create(questionId, schoolId, categoryId,
                "  题干  ", "  要点  ", creator, now);

        QuestionView view = QuestionView.of(question, "语文");

        assertThat(view.questionId()).isEqualTo(questionId);
        assertThat(view.categoryId()).isEqualTo(categoryId);
        assertThat(view.categoryName()).isEqualTo("语文");
        assertThat(view.stem()).isEqualTo("题干");
        assertThat(view.answerPoints()).isEqualTo("要点");
        assertThat(view.status()).isEqualTo("active");
        assertThat(view.createdBy()).isEqualTo(creator);
        assertThat(view.updatedBy()).isEqualTo(creator);
        assertThat(view.createdAt()).isEqualTo(now);
        assertThat(view.updatedAt()).isEqualTo(now);
        assertThat(view.enabled()).isTrue();
    }

    @Test
    void disabledQuestionIsNotEnabled() {
        Question question = Question.rehydrate(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "题干", "要点", QuestionStatus.INACTIVE,
                UUID.randomUUID(), UUID.randomUUID(), Instant.now(), Instant.now());

        assertThat(QuestionView.of(question, "").enabled()).isFalse();
    }
}
