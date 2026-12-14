package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m3classroom.application.port.MaterialExtractionError;
import com.shijiangtai.m3classroom.application.port.MaterialExtractionException;
import com.shijiangtai.m3classroom.application.port.MaterialObjectStorage;
import com.shijiangtai.m3classroom.application.port.MaterialTextExtractor;
import com.shijiangtai.m6training.application.view.TrainingMaterialView;
import com.shijiangtai.m6training.domain.TrainingError;
import com.shijiangtai.m6training.domain.TrainingException;
import com.shijiangtai.m6training.domain.TrainingMaterial;
import com.shijiangtai.m6training.domain.TrainingMaterialRepository;
import com.shijiangtai.m6training.domain.TrainingMaterialStatus;
import com.shijiangtai.m6training.domain.TrainingMaterialUsage;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(MockitoExtension.class)
class TrainingMaterialServiceImplTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID MATERIAL_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingMaterialRepository materialRepository;
    @Mock
    private MaterialTextExtractor textExtractor;
    @Mock
    private MaterialObjectStorage materialStorage;
    @Mock
    private M6Access access;
    @Mock
    private IdGenerator idGenerator;
    @Mock
    private ClockProvider clock;
    @Mock
    private MultipartFile file;

    private TrainingMaterialServiceImpl service;

    private final CurrentUser student = new CurrentUser(new AccountId(STUDENT_ID),
            new SchoolId(SCHOOL_ID), AccountType.STUDENT);

    @BeforeEach
    void setUp() {
        service = new TrainingMaterialServiceImpl(materialRepository, textExtractor,
                materialStorage, access, idGenerator, clock);
    }

    @Test
    void uploadFreeStoresObjectAndPersistsMaterial() throws IOException {
        byte[] bytes = "正文".getBytes(StandardCharsets.UTF_8);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("../../notes.PDF");
        when(textExtractor.supports("notes.PDF")).thenReturn(true);
        when(file.getSize()).thenReturn((long) bytes.length);
        when(file.getBytes()).thenReturn(bytes);
        when(file.getContentType()).thenReturn(null);
        when(textExtractor.extract(bytes, "notes.PDF", "application/octet-stream"))
                .thenReturn("正文");
        when(idGenerator.nextId()).thenReturn(MATERIAL_ID);
        when(clock.now()).thenReturn(NOW);
        when(materialRepository.save(any(TrainingMaterial.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingMaterialView view = service.uploadFree(student, file);

        assertThat(view.materialId()).isEqualTo(MATERIAL_ID);
        assertThat(view.filename()).isEqualTo("notes.PDF");
        assertThat(view.mime()).isEqualTo("application/octet-stream");
        assertThat(view.size()).isEqualTo(bytes.length);
        assertThat(view.charCount()).isEqualTo(2);
        assertThat(view.preview()).isEqualTo("正文");
        assertThat(view.status()).isEqualTo("uploaded");
        assertThat(view.usage()).isEqualTo("free_session");
        assertThat(view.templateId()).isNull();
        assertThat(view.expiresAt()).isEqualTo(NOW.plusSeconds(24 * 3600));
        String expectedKey = "training-materials/" + SCHOOL_ID + "/" + STUDENT_ID + "/"
                + MATERIAL_ID + ".pdf";
        verify(materialStorage).put(eq(expectedKey), eq(bytes), eq("application/octet-stream"));
        verify(materialRepository).save(any(TrainingMaterial.class));
        verify(access).requireStudent(student);
    }

    @Test
    void uploadTemplateUsesTemplatePrefixAndPersonalRoleGate() throws IOException {
        byte[] bytes = "text".getBytes(StandardCharsets.UTF_8);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("handout.md");
        when(textExtractor.supports("handout.md")).thenReturn(true);
        when(file.getSize()).thenReturn((long) bytes.length);
        when(file.getBytes()).thenReturn(bytes);
        when(file.getContentType()).thenReturn("text/markdown");
        when(textExtractor.extract(bytes, "handout.md", "text/markdown"))
                .thenReturn("正文");
        when(idGenerator.nextId()).thenReturn(MATERIAL_ID);
        when(clock.now()).thenReturn(NOW);
        when(materialRepository.save(any(TrainingMaterial.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TrainingMaterialView view = service.uploadTemplate(student, file);

        assertThat(view.usage()).isEqualTo("template");
        String expectedKey = "training-template-materials/" + SCHOOL_ID + "/" + STUDENT_ID
                + "/" + MATERIAL_ID + ".md";
        verify(materialStorage).put(eq(expectedKey), eq(bytes), eq("text/markdown"));
        verify(access).requirePersonal(student);
    }

    @Test
    void uploadRejectsEmptyMissingFilenameAndUnsupportedType() {
        assertThatThrownBy(() -> service.uploadFree(student, null))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);

        when(file.isEmpty()).thenReturn(true);
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);
    }

    @Test
    void uploadRejectsBlankFilenameAndUnsupportedExtension() {
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("  ");
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);

        when(file.getOriginalFilename()).thenReturn("notes.exe");
        when(textExtractor.supports("notes.exe")).thenReturn(false);
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_TYPE_UNSUPPORTED);
    }

    @Test
    void uploadRejectsOversizedFileAndUnreadableBytes() throws IOException {
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("notes.pdf");
        when(textExtractor.supports("notes.pdf")).thenReturn(true);
        when(file.getSize()).thenReturn(TrainingMaterial.MAX_SIZE_BYTES + 1);
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_TOO_LARGE);

        when(file.getSize()).thenReturn(4L);
        when(file.getBytes()).thenThrow(new IOException("boom"));
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_PARSE_FAILED);
    }

    @Test
    void uploadMapsExtractionFailuresAndBlankText() throws IOException {
        byte[] bytes = "text".getBytes(StandardCharsets.UTF_8);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("notes.pdf");
        when(textExtractor.supports("notes.pdf")).thenReturn(true);
        when(file.getSize()).thenReturn((long) bytes.length);
        when(file.getBytes()).thenReturn(bytes);
        when(file.getContentType()).thenReturn("application/pdf");
        when(textExtractor.extract(bytes, "notes.pdf", "application/pdf"))
                .thenThrow(new MaterialExtractionException(
                        MaterialExtractionError.UNSUPPORTED_TYPE, "unsupported"));
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_TYPE_UNSUPPORTED);

        doThrow(new MaterialExtractionException(
                MaterialExtractionError.NO_TEXT, "no text"))
                .when(textExtractor).extract(bytes, "notes.pdf", "application/pdf");
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_PARSE_FAILED);

        doReturn("  ").when(textExtractor).extract(bytes, "notes.pdf", "application/pdf");
        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.MATERIAL_PARSE_FAILED);
    }

    @Test
    void uploadRejectsStorageFailure() throws IOException {
        byte[] bytes = "text".getBytes(StandardCharsets.UTF_8);
        when(file.isEmpty()).thenReturn(false);
        when(file.getOriginalFilename()).thenReturn("notes.pdf");
        when(textExtractor.supports("notes.pdf")).thenReturn(true);
        when(file.getSize()).thenReturn((long) bytes.length);
        when(file.getBytes()).thenReturn(bytes);
        when(file.getContentType()).thenReturn("application/pdf");
        when(textExtractor.extract(bytes, "notes.pdf", "application/pdf"))
                .thenReturn("正文");
        when(idGenerator.nextId()).thenReturn(MATERIAL_ID);
        doThrow(new RuntimeException("minio down"))
                .when(materialStorage).put(any(), any(), any());

        assertThatThrownBy(() -> service.uploadFree(student, file))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.SERVICE_UNAVAILABLE);

        verify(materialRepository, never()).save(any());
    }

    @Test
    void deleteRemovesOnlyUploadedOwnedMaterial() {
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(student, MATERIAL_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);

        TrainingMaterial used = TrainingMaterial.create(MATERIAL_ID, STUDENT_ID,
                TrainingMaterialUsage.TEMPLATE, "handout.pdf", "application/pdf", 4,
                "training-template-materials/handout.pdf", "text", NOW,
                NOW.plusSeconds(3600));
        used.markUsed();
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.of(used));
        assertThatThrownBy(() -> service.delete(student, MATERIAL_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.TRAINING_MATERIAL_INVALID);

        TrainingMaterial uploaded = TrainingMaterial.create(MATERIAL_ID, STUDENT_ID,
                TrainingMaterialUsage.TEMPLATE, "handout.pdf", "application/pdf", 4,
                "training-template-materials/handout.pdf", "text", NOW,
                NOW.plusSeconds(3600));
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.of(uploaded));
        service.delete(student, MATERIAL_ID);
        assertThat(uploaded.status()).isEqualTo(TrainingMaterialStatus.DELETED);
        verify(materialStorage).delete("training-template-materials/handout.pdf");
        verify(materialRepository).save(uploaded);
    }

    @Test
    void deleteReportsStorageUnavailableWithoutMarkingDeleted() {
        TrainingMaterial uploaded = TrainingMaterial.create(MATERIAL_ID, STUDENT_ID,
                TrainingMaterialUsage.FREE_SESSION, "handout.pdf", "application/pdf", 4,
                "training-materials/handout.pdf", "text", NOW, NOW.plusSeconds(3600));
        when(materialRepository.findByIdAndOwner(MATERIAL_ID, STUDENT_ID))
                .thenReturn(Optional.of(uploaded));
        doThrow(new RuntimeException("minio down"))
                .when(materialStorage).delete("training-materials/handout.pdf");

        assertThatThrownBy(() -> service.delete(student, MATERIAL_ID))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.SERVICE_UNAVAILABLE);
        assertThat(uploaded.status()).isEqualTo(TrainingMaterialStatus.UPLOADED);
        verify(materialRepository, never()).save(any());
    }
}
