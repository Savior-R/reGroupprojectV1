package com.shijiangtai.m5question.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m5question.domain.Library;
import com.shijiangtai.m5question.domain.LibraryRepository;
import com.shijiangtai.shared.domain.SchoolId;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class SeedServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private LibraryRepository libraryRepository;
    @Mock
    private LibraryInitializer libraryInitializer;

    @InjectMocks
    private SeedServiceImpl seedService;

    private final SchoolId schoolId = new SchoolId(SCHOOL_ID);

    @Test
    void ensureLibraryDoesNothingWhenLibraryExists() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID))
                .thenReturn(Optional.of(Library.create(UUID.randomUUID(), SCHOOL_ID, "v1", NOW)));

        seedService.ensureLibrary(schoolId);

        verifyNoInteractions(libraryInitializer);
    }

    @Test
    void ensureLibraryInitializesMissingLibrary() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID)).thenReturn(Optional.empty());

        seedService.ensureLibrary(schoolId);

        verify(libraryInitializer).initialize(schoolId);
    }

    @Test
    void ensureLibrarySwallowsConcurrentInitializationRace() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID)).thenReturn(Optional.empty());
        doThrow(new DataIntegrityViolationException("duplicate"))
                .when(libraryInitializer).initialize(schoolId);

        assertThatCode(() -> seedService.ensureLibrary(schoolId))
                .doesNotThrowAnyException();
    }

    @Test
    void onSchoolCreatedDelegatesToEnsureLibrary() {
        when(libraryRepository.findBySchoolId(SCHOOL_ID)).thenReturn(Optional.empty());

        seedService.onSchoolCreated(schoolId);

        verify(libraryInitializer).initialize(schoolId);
    }
}
