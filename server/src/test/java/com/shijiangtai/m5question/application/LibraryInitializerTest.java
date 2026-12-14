package com.shijiangtai.m5question.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m5question.domain.Category;
import com.shijiangtai.m5question.domain.CategoryRepository;
import com.shijiangtai.m5question.domain.Library;
import com.shijiangtai.m5question.domain.LibraryRepository;
import com.shijiangtai.m5question.domain.Question;
import com.shijiangtai.m5question.domain.QuestionRepository;
import com.shijiangtai.m5question.domain.QuestionStatus;
import com.shijiangtai.m5question.domain.SeedCatalog;
import com.shijiangtai.m5question.infrastructure.seed.SeedCatalogLoader;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.IdGenerator;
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
class LibraryInitializerTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID LIBRARY_ID = UUID.randomUUID();
    private static final UUID CATEGORY_ID = UUID.randomUUID();
    private static final UUID QUESTION_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private LibraryRepository libraryRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private QuestionRepository questionRepository;
    @Mock
    private SeedCatalogLoader seedCatalogLoader;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clockProvider;

    @InjectMocks
    private LibraryInitializer initializer;

    private final SchoolId schoolId = new SchoolId(SCHOOL_ID);

    @Test
    void returnsFalseWhenLibraryAlreadyExists() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID))
                .thenReturn(Optional.of(Library.create(LIBRARY_ID, SCHOOL_ID, "v1", NOW)));

        assertThat(initializer.initialize(schoolId)).isFalse();

        verifyNoInteractions(seedCatalogLoader, categoryRepository, questionRepository);
    }

    @Test
    void copiesValidSeedEntriesAndSkipsInvalidOnes() {
        SeedCatalog catalog = new SeedCatalog("v1",
                List.of(new SeedCatalog.SeedCategory("语文", 1),
                        new SeedCatalog.SeedCategory("  ", 2)),
                List.of(new SeedCatalog.SeedQuestion("语文", "题干", "要点"),
                        new SeedCatalog.SeedQuestion("语文", "  ", "要点"),
                        new SeedCatalog.SeedQuestion("数学", "题干", "要点")));
        when(libraryRepository.findBySchoolId(SCHOOL_ID)).thenReturn(Optional.empty());
        when(seedCatalogLoader.load()).thenReturn(catalog);
        when(clockProvider.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(LIBRARY_ID, CATEGORY_ID, QUESTION_ID);
        when(categoryRepository.findBySchoolAndName(SCHOOL_ID, "语文"))
                .thenReturn(Optional.empty());
        when(categoryRepository.save(any(Category.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(questionRepository.save(any(Question.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(initializer.initialize(schoolId)).isTrue();

        verify(categoryRepository).save(any(Category.class));
        verify(questionRepository).save(argThat(question ->
                question.categoryId().equals(CATEGORY_ID)
                        && question.stem().equals("题干")
                        && question.answerPoints().equals("要点")));
        verify(libraryRepository).save(any(Library.class));
    }

    @Test
    void reusesExistingCategoryWhenSeeding() {
        SeedCatalog catalog = new SeedCatalog("v1",
                List.of(new SeedCatalog.SeedCategory("语文", 1)),
                List.of(new SeedCatalog.SeedQuestion("语文", "题干", "要点")));
        Category existing = Category.rehydrate(CATEGORY_ID, SCHOOL_ID, "语文", 1,
                QuestionStatus.ACTIVE, null, null, NOW, NOW);
        when(libraryRepository.findBySchoolId(SCHOOL_ID)).thenReturn(Optional.empty());
        when(seedCatalogLoader.load()).thenReturn(catalog);
        when(clockProvider.now()).thenReturn(NOW);
        when(idGenerator.nextId()).thenReturn(LIBRARY_ID, QUESTION_ID);
        when(categoryRepository.findBySchoolAndName(SCHOOL_ID, "语文"))
                .thenReturn(Optional.of(existing));
        when(questionRepository.save(any(Question.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(initializer.initialize(schoolId)).isTrue();

        verify(categoryRepository, never()).save(any(Category.class));
        verify(questionRepository).save(argThat(question ->
                question.categoryId().equals(CATEGORY_ID)));
    }
}
