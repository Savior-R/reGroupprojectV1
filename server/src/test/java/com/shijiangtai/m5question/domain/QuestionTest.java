package com.shijiangtai.m5question.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QuestionTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID CATEGORY_ID = UUID.randomUUID();
    private static final UUID OTHER_CATEGORY_ID = UUID.randomUUID();
    private static final UUID CREATOR = UUID.randomUUID();
    private static final UUID UPDATER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(60);

    @Test
    void createTrimsContentAndStartsActive() {
        Question question = Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "  请谈谈你的教育理念  ", "  以学生发展为本  ", CREATOR, NOW);

        assertThat(question.id()).isEqualTo(ID);
        assertThat(question.schoolId()).isEqualTo(SCHOOL_ID);
        assertThat(question.categoryId()).isEqualTo(CATEGORY_ID);
        assertThat(question.stem()).isEqualTo("请谈谈你的教育理念");
        assertThat(question.answerPoints()).isEqualTo("以学生发展为本");
        assertThat(question.status()).isEqualTo(QuestionStatus.ACTIVE);
        assertThat(question.createdBy()).isEqualTo(CREATOR);
        assertThat(question.updatedBy()).isEqualTo(CREATOR);
        assertThat(question.createdAt()).isEqualTo(NOW);
        assertThat(question.updatedAt()).isEqualTo(NOW);
        assertThat(question.isActive()).isTrue();
        assertThat(question.hasAnswerPoints()).isTrue();
    }

    @Test
    void createRejectsMissingOrBlankAnswerPoints() {
        assertThatThrownBy(() -> Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "请谈谈你的教育理念", null, CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.ANSWER_POINTS_MISSING);
        assertThatThrownBy(() -> Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "请谈谈你的教育理念", "   ", CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.ANSWER_POINTS_MISSING);
    }

    @Test
    void createRejectsBlankOrTooLongStem() {
        assertThatThrownBy(() -> Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "   ", "要点", CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "a".repeat(Question.MAX_STEM_LENGTH + 1), "要点", CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void createRejectsTooLongAnswerPoints() {
        assertThatThrownBy(() -> Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "题干", "a".repeat(Question.MAX_ANSWER_POINTS_LENGTH + 1), CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void updateChangesCategoryContentAndStatus() {
        Question question = Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "旧题干", "旧要点", CREATOR, NOW);

        question.update(OTHER_CATEGORY_ID, "  新题干  ", "  新要点  ",
                QuestionStatus.INACTIVE, UPDATER, LATER);

        assertThat(question.categoryId()).isEqualTo(OTHER_CATEGORY_ID);
        assertThat(question.stem()).isEqualTo("新题干");
        assertThat(question.answerPoints()).isEqualTo("新要点");
        assertThat(question.status()).isEqualTo(QuestionStatus.INACTIVE);
        assertThat(question.updatedBy()).isEqualTo(UPDATER);
        assertThat(question.updatedAt()).isEqualTo(LATER);
        assertThat(question.isActive()).isFalse();
    }

    @Test
    void updateKeepsExistingValuesWhenPatchFieldsAreNull() {
        Question question = Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "旧题干", "旧要点", CREATOR, NOW);

        question.update(null, null, null, null, UPDATER, LATER);

        assertThat(question.categoryId()).isEqualTo(CATEGORY_ID);
        assertThat(question.stem()).isEqualTo("旧题干");
        assertThat(question.answerPoints()).isEqualTo("旧要点");
        assertThat(question.status()).isEqualTo(QuestionStatus.ACTIVE);
        assertThat(question.updatedBy()).isEqualTo(UPDATER);
        assertThat(question.updatedAt()).isEqualTo(LATER);
    }

    @Test
    void updateRejectsBlankStemOrAnswerPoints() {
        Question question = Question.create(ID, SCHOOL_ID, CATEGORY_ID,
                "旧题干", "旧要点", CREATOR, NOW);

        assertThatThrownBy(() -> question.update(null, "  ", null, null, UPDATER, LATER))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> question.update(null, null, "  ", null, UPDATER, LATER))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.ANSWER_POINTS_MISSING);
    }

    @Test
    void rehydratePreservesState() {
        Question question = Question.rehydrate(ID, SCHOOL_ID, CATEGORY_ID,
                "题干", "要点", QuestionStatus.INACTIVE, CREATOR, UPDATER, NOW, LATER);

        assertThat(question.stem()).isEqualTo("题干");
        assertThat(question.answerPoints()).isEqualTo("要点");
        assertThat(question.status()).isEqualTo(QuestionStatus.INACTIVE);
        assertThat(question.createdBy()).isEqualTo(CREATOR);
        assertThat(question.updatedBy()).isEqualTo(UPDATER);
        assertThat(question.createdAt()).isEqualTo(NOW);
        assertThat(question.updatedAt()).isEqualTo(LATER);
        assertThat(question.hasAnswerPoints()).isTrue();
    }
}
