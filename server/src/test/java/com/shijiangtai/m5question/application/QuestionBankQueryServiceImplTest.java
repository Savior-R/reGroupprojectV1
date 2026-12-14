package com.shijiangtai.m5question.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m5question.domain.Category;
import com.shijiangtai.m5question.domain.CategoryRepository;
import com.shijiangtai.m5question.domain.CategoryView;
import com.shijiangtai.m5question.domain.Question;
import com.shijiangtai.m5question.domain.QuestionRepository;
import com.shijiangtai.m5question.domain.QuestionStatus;
import com.shijiangtai.m5question.domain.QuestionView;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.domain.PageResult;
import com.shijiangtai.shared.domain.SchoolId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class QuestionBankQueryServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID CATEGORY_ID = UUID.randomUUID();
    private static final UUID QUESTION_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private QuestionRepository questionRepository;
    @Mock
    private SeedService seedService;

    @InjectMocks
    private QuestionBankQueryServiceImpl service;

    private final SchoolId schoolId = new SchoolId(SCHOOL_ID);

    @Test
    void listActiveCategoriesMapsActiveCategories() {
        when(categoryRepository.listBySchool(SCHOOL_ID, QuestionStatus.ACTIVE, null))
                .thenReturn(List.of(category()));

        List<CategoryView> views = service.listActiveCategories(schoolId);

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.categoryId()).isEqualTo(CATEGORY_ID);
            assertThat(view.name()).isEqualTo("语文");
        });
    }

    @Test
    void listActiveQuestionsClampsPageAndSize() {
        when(categoryRepository.listBySchool(SCHOOL_ID, QuestionStatus.ACTIVE, null))
                .thenReturn(List.of(category()));
        when(categoryRepository.listBySchool(SCHOOL_ID, null, null))
                .thenReturn(List.of(category()));
        when(questionRepository.search(SCHOOL_ID, List.of(CATEGORY_ID), null,
                QuestionStatus.ACTIVE, null, 1, 100))
                .thenReturn(new PageResult<>(List.of(question()), 1, 1, 100));

        PageResult<QuestionView> result = service.listActiveQuestions(
                schoolId, null, null, 0, 1000);

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(100);
        assertThat(result.items()).singleElement().satisfies(view -> {
            assertThat(view.questionId()).isEqualTo(QUESTION_ID);
            assertThat(view.categoryName()).isEqualTo("语文");
        });
    }

    @Test
    void listActiveQuestionsReturnsEmptyForInactiveCategory() {
        when(categoryRepository.listBySchool(SCHOOL_ID, QuestionStatus.ACTIVE, null))
                .thenReturn(List.of(category()));

        PageResult<QuestionView> result = service.listActiveQuestions(
                schoolId, UUID.randomUUID(), "教育", 2, 20);

        assertThat(result.items()).isEmpty();
        assertThat(result.total()).isZero();
        assertThat(result.page()).isEqualTo(2);
        assertThat(result.size()).isEqualTo(20);
        verifyNoInteractions(questionRepository);
    }

    @Test
    void getQuestionMapsCategoryName() {
        when(questionRepository.findBySchoolAndId(SCHOOL_ID, QUESTION_ID))
                .thenReturn(Optional.of(question()));
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, CATEGORY_ID))
                .thenReturn(Optional.of(category()));

        QuestionView view = service.getQuestion(schoolId, QUESTION_ID);

        assertThat(view.questionId()).isEqualTo(QUESTION_ID);
        assertThat(view.categoryName()).isEqualTo("语文");
    }

    @Test
    void getQuestionDistinguishesCrossSchoolFromMissing() {
        UUID questionId = UUID.randomUUID();
        when(questionRepository.findBySchoolAndId(SCHOOL_ID, questionId))
                .thenReturn(Optional.empty());
        when(questionRepository.findById(questionId)).thenReturn(Optional.of(question()));

        assertThatThrownBy(() -> service.getQuestion(schoolId, questionId))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.CROSS_SCHOOL_ACCESS);
    }

    @Test
    void getQuestionReportsMissingQuestion() {
        UUID questionId = UUID.randomUUID();
        when(questionRepository.findBySchoolAndId(SCHOOL_ID, questionId))
                .thenReturn(Optional.empty());
        when(questionRepository.findById(questionId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getQuestion(schoolId, questionId))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void getQuestionsReturnsEmptyForNullOrEmptyIds() {
        assertThat(service.getQuestions(schoolId, null)).isEmpty();
        assertThat(service.getQuestions(schoolId, List.of())).isEmpty();

        verifyNoInteractions(questionRepository, categoryRepository);
    }

    @Test
    void getQuestionsMapsFoundQuestions() {
        when(categoryRepository.listBySchool(SCHOOL_ID, null, null))
                .thenReturn(List.of(category()));
        when(questionRepository.findBySchoolAndIds(SCHOOL_ID, List.of(QUESTION_ID)))
                .thenReturn(List.of(question()));

        List<QuestionView> views = service.getQuestions(schoolId, List.of(QUESTION_ID));

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.questionId()).isEqualTo(QUESTION_ID);
            assertThat(view.categoryName()).isEqualTo("语文");
        });
    }

    private Category category() {
        return Category.rehydrate(CATEGORY_ID, SCHOOL_ID, "语文", 1,
                QuestionStatus.ACTIVE, ACCOUNT_ID, ACCOUNT_ID, NOW, NOW);
    }

    private Question question() {
        return Question.rehydrate(QUESTION_ID, SCHOOL_ID, CATEGORY_ID, "题干", "要点",
                QuestionStatus.ACTIVE, ACCOUNT_ID, ACCOUNT_ID, NOW, NOW);
    }
}
