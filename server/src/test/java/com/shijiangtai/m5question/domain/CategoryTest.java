package com.shijiangtai.m5question.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CategoryTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID CREATOR = UUID.randomUUID();
    private static final UUID UPDATER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(60);

    @Test
    void createTrimsNameAndDefaultsSortOrderToZero() {
        Category category = Category.create(ID, SCHOOL_ID, "  语文  ", null, CREATOR, NOW);

        assertThat(category.id()).isEqualTo(ID);
        assertThat(category.schoolId()).isEqualTo(SCHOOL_ID);
        assertThat(category.name()).isEqualTo("语文");
        assertThat(category.sortOrder()).isZero();
        assertThat(category.status()).isEqualTo(QuestionStatus.ACTIVE);
        assertThat(category.createdBy()).isEqualTo(CREATOR);
        assertThat(category.updatedBy()).isEqualTo(CREATOR);
        assertThat(category.createdAt()).isEqualTo(NOW);
        assertThat(category.updatedAt()).isEqualTo(NOW);
        assertThat(category.isActive()).isTrue();
    }

    @Test
    void createKeepsExplicitSortOrder() {
        Category category = Category.create(ID, SCHOOL_ID, "数学", 3, CREATOR, NOW);

        assertThat(category.sortOrder()).isEqualTo(3);
    }

    @Test
    void createRejectsMissingBlankOrTooLongName() {
        assertThatThrownBy(() -> Category.create(ID, SCHOOL_ID, null, 0, CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> Category.create(ID, SCHOOL_ID, "   ", 0, CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> Category.create(ID, SCHOOL_ID,
                "a".repeat(Category.MAX_NAME_LENGTH + 1), 0, CREATOR, NOW))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void updateOnlyProvidedFieldsAndTracksAudit() {
        Category category = Category.create(ID, SCHOOL_ID, "语文", 0, CREATOR, NOW);

        category.update("  数学  ", 5, QuestionStatus.INACTIVE, UPDATER, LATER);

        assertThat(category.name()).isEqualTo("数学");
        assertThat(category.sortOrder()).isEqualTo(5);
        assertThat(category.status()).isEqualTo(QuestionStatus.INACTIVE);
        assertThat(category.updatedBy()).isEqualTo(UPDATER);
        assertThat(category.updatedAt()).isEqualTo(LATER);
        assertThat(category.isActive()).isFalse();
    }

    @Test
    void updateKeepsExistingValuesWhenPatchFieldsAreNull() {
        Category category = Category.create(ID, SCHOOL_ID, "语文", 2, CREATOR, NOW);

        category.update(null, null, null, UPDATER, LATER);

        assertThat(category.name()).isEqualTo("语文");
        assertThat(category.sortOrder()).isEqualTo(2);
        assertThat(category.status()).isEqualTo(QuestionStatus.ACTIVE);
        assertThat(category.updatedBy()).isEqualTo(UPDATER);
        assertThat(category.updatedAt()).isEqualTo(LATER);
    }

    @Test
    void updateRejectsBlankName() {
        Category category = Category.create(ID, SCHOOL_ID, "语文", 0, CREATOR, NOW);

        assertThatThrownBy(() -> category.update("  ", null, null, UPDATER, LATER))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void rehydratePreservesState() {
        Category category = Category.rehydrate(ID, SCHOOL_ID, "英语", 4,
                QuestionStatus.INACTIVE, CREATOR, UPDATER, NOW, LATER);

        assertThat(category.name()).isEqualTo("英语");
        assertThat(category.sortOrder()).isEqualTo(4);
        assertThat(category.status()).isEqualTo(QuestionStatus.INACTIVE);
        assertThat(category.createdBy()).isEqualTo(CREATOR);
        assertThat(category.updatedBy()).isEqualTo(UPDATER);
        assertThat(category.createdAt()).isEqualTo(NOW);
        assertThat(category.updatedAt()).isEqualTo(LATER);
    }
}
