package com.shijiangtai.m5question.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m5question.application.command.CreateCategoryCommand;
import com.shijiangtai.m5question.application.command.CreateQuestionCommand;
import com.shijiangtai.m5question.application.command.QuestionQuery;
import com.shijiangtai.m5question.application.command.UpdateCategoryCommand;
import com.shijiangtai.m5question.application.command.UpdateQuestionCommand;
import com.shijiangtai.m5question.application.view.DemoInitView;
import com.shijiangtai.m5question.domain.Category;
import com.shijiangtai.m5question.domain.CategoryRepository;
import com.shijiangtai.m5question.domain.CategoryView;
import com.shijiangtai.m5question.domain.Library;
import com.shijiangtai.m5question.domain.LibraryRepository;
import com.shijiangtai.m5question.domain.Question;
import com.shijiangtai.m5question.domain.QuestionRepository;
import com.shijiangtai.m5question.domain.QuestionStatus;
import com.shijiangtai.m5question.domain.QuestionView;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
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
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class QuestionBankApplicationServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID ACCOUNT_ID = UUID.randomUUID();
    private static final UUID CATEGORY_ID = UUID.randomUUID();
    private static final UUID OTHER_CATEGORY_ID = UUID.randomUUID();
    private static final UUID QUESTION_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private QuestionRepository questionRepository;
    @Mock
    private LibraryRepository libraryRepository;
    @Mock
    private SeedService seedService;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clockProvider;

    @InjectMocks
    private QuestionBankApplicationServiceImpl service;

    private final CurrentUser teacher = new CurrentUser(
            new AccountId(ACCOUNT_ID), new SchoolId(SCHOOL_ID), AccountType.TEACHER);
    private final CurrentUser student = new CurrentUser(
            new AccountId(ACCOUNT_ID), new SchoolId(SCHOOL_ID), AccountType.STUDENT);

    @Test
    void listCategoriesRejectsStudent() {
        assertThatThrownBy(() -> service.listCategories(student, null, null))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.ROLE_NOT_ALLOWED);

        verifyNoInteractions(categoryRepository, seedService);
    }

    @Test
    void listCategoriesParsesStatusAndMapsViews() {
        when(categoryRepository.listBySchool(SCHOOL_ID, QuestionStatus.INACTIVE, "语"))
                .thenReturn(List.of(category(QuestionStatus.INACTIVE)));

        List<CategoryView> views = service.listCategories(teacher, "inactive", "语");

        assertThat(views).singleElement().satisfies(view -> {
            assertThat(view.categoryId()).isEqualTo(CATEGORY_ID);
            assertThat(view.name()).isEqualTo("语文");
            assertThat(view.status()).isEqualTo("inactive");
        });
        verify(seedService).ensureLibrary(new SchoolId(SCHOOL_ID));
    }

    @Test
    void listCategoriesTreatsBlankStatusAsNoFilter() {
        when(categoryRepository.listBySchool(SCHOOL_ID, null, null)).thenReturn(List.of());

        assertThat(service.listCategories(teacher, " ", null)).isEmpty();
    }

    @Test
    void createCategoryUsesNextSortOrderWhenMissing() {
        when(categoryRepository.nextSortOrder(SCHOOL_ID)).thenReturn(7);
        when(categoryRepository.findBySchoolAndName(SCHOOL_ID, "语文")).thenReturn(Optional.empty());
        when(idGenerator.nextId()).thenReturn(CATEGORY_ID);
        when(clockProvider.now()).thenReturn(NOW);
        when(categoryRepository.save(any(Category.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CategoryView view = service.createCategory(teacher,
                new CreateCategoryCommand("  语文  ", null));

        assertThat(view.categoryId()).isEqualTo(CATEGORY_ID);
        assertThat(view.name()).isEqualTo("语文");
        assertThat(view.sortOrder()).isEqualTo(7);
        assertThat(view.status()).isEqualTo("active");
        verify(categoryRepository).save(any(Category.class));
    }

    @Test
    void createCategoryRejectsDuplicateNameBeforeSaving() {
        when(categoryRepository.findBySchoolAndName(SCHOOL_ID, "语文"))
                .thenReturn(Optional.of(category(QuestionStatus.ACTIVE)));
        when(idGenerator.nextId()).thenReturn(CATEGORY_ID);
        when(clockProvider.now()).thenReturn(NOW);

        assertThatThrownBy(() -> service.createCategory(teacher,
                new CreateCategoryCommand("语文", 2)))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        verify(categoryRepository, never()).save(any());
    }

    @Test
    void createCategoryTranslatesUniqueConstraintRace() {
        when(categoryRepository.findBySchoolAndName(SCHOOL_ID, "语文")).thenReturn(Optional.empty());
        when(idGenerator.nextId()).thenReturn(CATEGORY_ID);
        when(clockProvider.now()).thenReturn(NOW);
        when(categoryRepository.save(any(Category.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.createCategory(teacher,
                new CreateCategoryCommand("语文", 2)))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void updateCategoryDistinguishesCrossSchoolFromMissing() {
        UUID categoryId = UUID.randomUUID();
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, categoryId)).thenReturn(Optional.empty());
        when(categoryRepository.findById(categoryId))
                .thenReturn(Optional.of(category(QuestionStatus.ACTIVE)));

        assertThatThrownBy(() -> service.updateCategory(teacher, categoryId,
                new UpdateCategoryCommand(null, null, null)))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.CROSS_SCHOOL_ACCESS);
    }

    @Test
    void updateCategoryReportsMissingCategory() {
        UUID categoryId = UUID.randomUUID();
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, categoryId)).thenReturn(Optional.empty());
        when(categoryRepository.findById(categoryId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateCategory(teacher, categoryId,
                new UpdateCategoryCommand(null, null, null)))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void updateCategorySkipsUniquenessWhenNameIsUnchanged() {
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, CATEGORY_ID))
                .thenReturn(Optional.of(category(QuestionStatus.ACTIVE)));
        when(categoryRepository.save(any(Category.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(clockProvider.now()).thenReturn(NOW);

        CategoryView view = service.updateCategory(teacher, CATEGORY_ID,
                new UpdateCategoryCommand(" 语文 ", null, "inactive"));

        assertThat(view.status()).isEqualTo("inactive");
        assertThat(view.name()).isEqualTo("语文");
        verify(categoryRepository, never())
                .existsBySchoolAndNameExcluding(any(), any(), any());
    }

    @Test
    void updateCategoryRejectsDuplicateChangedName() {
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, CATEGORY_ID))
                .thenReturn(Optional.of(category(QuestionStatus.ACTIVE)));
        when(categoryRepository.existsBySchoolAndNameExcluding(SCHOOL_ID, "数学", CATEGORY_ID))
                .thenReturn(true);

        assertThatThrownBy(() -> service.updateCategory(teacher, CATEGORY_ID,
                new UpdateCategoryCommand("数学", null, null)))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        verify(categoryRepository, never()).save(any());
    }

    @Test
    void listQuestionsRejectsMalformedCategoryUuid() {
        assertThatThrownBy(() -> service.listQuestions(teacher,
                new QuestionQuery("not-a-uuid", null, null, 1, 10)))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void listQuestionsActiveStatusFiltersDisabledCategories() {
        Category active = category(QuestionStatus.ACTIVE);
        Question question = question(CATEGORY_ID);
        when(categoryRepository.listBySchool(SCHOOL_ID, QuestionStatus.ACTIVE, null))
                .thenReturn(List.of(active));
        when(categoryRepository.listBySchool(SCHOOL_ID, null, null))
                .thenReturn(List.of(active));
        when(questionRepository.search(SCHOOL_ID, List.of(CATEGORY_ID), null,
                QuestionStatus.ACTIVE, "教育", 1, 10))
                .thenReturn(new PageResult<>(List.of(question), 1, 1, 10));

        PageResult<QuestionView> result = service.listQuestions(teacher,
                new QuestionQuery(null, "active", "教育", 1, 10));

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.items()).singleElement().satisfies(view -> {
            assertThat(view.questionId()).isEqualTo(QUESTION_ID);
            assertThat(view.categoryName()).isEqualTo("语文");
        });
    }

    @Test
    void createQuestionRejectsInactiveCategory() {
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, CATEGORY_ID))
                .thenReturn(Optional.of(category(QuestionStatus.INACTIVE)));

        assertThatThrownBy(() -> service.createQuestion(teacher,
                new CreateQuestionCommand(CATEGORY_ID, "题干", "要点")))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        verify(questionRepository, never()).save(any());
    }

    @Test
    void createQuestionTrimsContentAndMapsCategoryName() {
        Category active = category(QuestionStatus.ACTIVE);
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, CATEGORY_ID))
                .thenReturn(Optional.of(active));
        when(idGenerator.nextId()).thenReturn(QUESTION_ID);
        when(clockProvider.now()).thenReturn(NOW);
        when(questionRepository.save(any(Question.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        QuestionView view = service.createQuestion(teacher,
                new CreateQuestionCommand(CATEGORY_ID, "  题干  ", "  要点  "));

        assertThat(view.questionId()).isEqualTo(QUESTION_ID);
        assertThat(view.categoryId()).isEqualTo(CATEGORY_ID);
        assertThat(view.categoryName()).isEqualTo("语文");
        assertThat(view.stem()).isEqualTo("题干");
        assertThat(view.answerPoints()).isEqualTo("要点");
        assertThat(view.status()).isEqualTo("active");
    }

    @Test
    void createQuestionDistinguishesCrossSchoolCategory() {
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, CATEGORY_ID)).thenReturn(Optional.empty());
        when(categoryRepository.findById(CATEGORY_ID))
                .thenReturn(Optional.of(category(QuestionStatus.ACTIVE)));

        assertThatThrownBy(() -> service.createQuestion(teacher,
                new CreateQuestionCommand(CATEGORY_ID, "题干", "要点")))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.CROSS_SCHOOL_ACCESS);
    }

    @Test
    void updateQuestionMovesToActiveCategoryAndUpdatesFields() {
        Question question = question(CATEGORY_ID);
        Category target = Category.rehydrate(OTHER_CATEGORY_ID, SCHOOL_ID, "数学", 2,
                QuestionStatus.ACTIVE, ACCOUNT_ID, ACCOUNT_ID, NOW, NOW);
        when(questionRepository.findBySchoolAndId(SCHOOL_ID, QUESTION_ID))
                .thenReturn(Optional.of(question));
        when(categoryRepository.findBySchoolAndId(SCHOOL_ID, OTHER_CATEGORY_ID))
                .thenReturn(Optional.of(target));
        when(questionRepository.save(any(Question.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(clockProvider.now()).thenReturn(NOW);

        QuestionView view = service.updateQuestion(teacher, QUESTION_ID,
                new UpdateQuestionCommand(OTHER_CATEGORY_ID, "  新题干  ", "  新要点  ", "inactive"));

        assertThat(view.categoryId()).isEqualTo(OTHER_CATEGORY_ID);
        assertThat(view.categoryName()).isEqualTo("数学");
        assertThat(view.stem()).isEqualTo("新题干");
        assertThat(view.answerPoints()).isEqualTo("新要点");
        assertThat(view.status()).isEqualTo("inactive");
    }

    @Test
    void initDemoReturnsSeedVersion() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID))
                .thenReturn(Optional.of(Library.create(UUID.randomUUID(), SCHOOL_ID, "v1", NOW)));

        DemoInitView view = service.initDemo(teacher);

        assertThat(view.initialized()).isTrue();
        assertThat(view.seedVersion()).isEqualTo("v1");
    }

    @Test
    void initDemoFailsWhenLibraryIsMissing() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.initDemo(teacher))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    private Category category(QuestionStatus status) {
        return Category.rehydrate(CATEGORY_ID, SCHOOL_ID, "语文", 1, status,
                ACCOUNT_ID, ACCOUNT_ID, NOW, NOW);
    }

    private Question question(UUID categoryId) {
        return Question.rehydrate(QUESTION_ID, SCHOOL_ID, categoryId, "题干", "要点",
                QuestionStatus.ACTIVE, ACCOUNT_ID, ACCOUNT_ID, NOW, NOW);
    }
}
