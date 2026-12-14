package com.shijiangtai.m5question.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LibraryTest {

    @Test
    void createUsesSameTimestampForCreatedAndUpdated() {
        UUID id = UUID.randomUUID();
        UUID schoolId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        Library library = Library.create(id, schoolId, "v1", now);

        assertThat(library.id()).isEqualTo(id);
        assertThat(library.schoolId()).isEqualTo(schoolId);
        assertThat(library.seedVersion()).isEqualTo("v1");
        assertThat(library.createdAt()).isEqualTo(now);
        assertThat(library.updatedAt()).isEqualTo(now);
    }

    @Test
    void rehydratePreservesTimestamps() {
        UUID id = UUID.randomUUID();
        UUID schoolId = UUID.randomUUID();
        Instant created = Instant.parse("2026-01-01T00:00:00Z");
        Instant updated = created.plusSeconds(60);

        Library library = Library.rehydrate(id, schoolId, "v2", created, updated);

        assertThat(library.seedVersion()).isEqualTo("v2");
        assertThat(library.createdAt()).isEqualTo(created);
        assertThat(library.updatedAt()).isEqualTo(updated);
    }
}
