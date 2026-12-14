package com.shijiangtai.m5question.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CategoryViewTest {

    @Test
    void mapsCategoryFields() {
        UUID id = UUID.randomUUID();
        UUID schoolId = UUID.randomUUID();
        UUID creator = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        Category category = Category.rehydrate(id, schoolId, "语文", 3,
                QuestionStatus.INACTIVE, creator, creator, now, now);

        CategoryView view = CategoryView.of(category);

        assertThat(view.categoryId()).isEqualTo(id);
        assertThat(view.name()).isEqualTo("语文");
        assertThat(view.sortOrder()).isEqualTo(3);
        assertThat(view.status()).isEqualTo("inactive");
        assertThat(view.createdAt()).isEqualTo(now);
        assertThat(view.updatedAt()).isEqualTo(now);
    }
}
