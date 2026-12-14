package com.shijiangtai.m6training.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingDefaults;
import com.shijiangtai.m6training.domain.TrainingDuration;
import com.shijiangtai.m6training.domain.TrainingLevel;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingPublicationStatus;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplatePublication;
import com.shijiangtai.m6training.domain.TrainingTemplatePublicationRepository;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.TrainingUnpublishReason;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort.CourseInfo;
import com.shijiangtai.shared.application.ClockProvider;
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
class TrainingTemplateReconcilerTest {

    private static final UUID TEMPLATE_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID OWNER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TrainingTemplatePublicationRepository publicationRepository;
    @Mock
    private TrainingTemplateRepository templateRepository;
    @Mock
    private CourseDirectoryPort courseDirectoryPort;
    @Mock
    private TrainingTemplateLifecycle lifecycle;
    @Mock
    private ClockProvider clock;

    @InjectMocks
    private TrainingTemplateReconciler reconciler;

    @Test
    void unpublishesWhenTemplateIsMissing() {
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());

        reconciler.reconcile();

        assertThat(publication.status()).isEqualTo(TrainingPublicationStatus.UNPUBLISHED);
        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.TEMPLATE_DELETED);
        verify(publicationRepository).save(publication);
        verify(lifecycle).cancelPreparingSessions(TEMPLATE_ID, NOW);
    }

    @Test
    void unpublishesWhenTemplateIsArchived() {
        TrainingTemplate archived = template(TrainingOwnerRole.TEACHER);
        archived.archive(NOW);
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(archived));

        reconciler.reconcile();

        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.TEMPLATE_DELETED);
    }

    @Test
    void unpublishesWhenTemplateIsNotTeacherOwned() {
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.STUDENT)));

        reconciler.reconcile();

        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.TEMPLATE_DELETED);
    }

    @Test
    void unpublishesWhenCourseIsMissing() {
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER)));
        when(courseDirectoryPort.findCourse(COURSE_ID)).thenReturn(Optional.empty());

        reconciler.reconcile();

        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.COURSE_ARCHIVED);
    }

    @Test
    void unpublishesWhenCourseIsArchived() {
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID))
                .thenReturn(Optional.of(template(TrainingOwnerRole.TEACHER)));
        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(
                        COURSE_ID, UUID.randomUUID(), "课程", false, NOW)));

        reconciler.reconcile();

        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.COURSE_ARCHIVED);
    }

    @Test
    void unpublishesWhenOwnerLeftTeacherGroup() {
        TrainingTemplate template = template(TrainingOwnerRole.TEACHER);
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(template));
        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程",
                        true, NOW.plusSeconds(3600))));
        when(courseDirectoryPort.isActiveTeacher(COURSE_ID, OWNER_ID)).thenReturn(false);

        reconciler.reconcile();

        assertThat(publication.unpublishReason())
                .isEqualTo(TrainingUnpublishReason.TEACHER_REMOVED);
    }

    @Test
    void keepsPublicationWhenTemplateCourseAndTeacherAreValid() {
        TrainingTemplate template = template(TrainingOwnerRole.TEACHER);
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(template));
        when(courseDirectoryPort.findCourse(COURSE_ID))
                .thenReturn(Optional.of(new CourseInfo(COURSE_ID, UUID.randomUUID(), "课程",
                        true, NOW.plusSeconds(3600))));
        when(courseDirectoryPort.isActiveTeacher(COURSE_ID, OWNER_ID)).thenReturn(true);

        reconciler.reconcile();

        assertThat(publication.status()).isEqualTo(TrainingPublicationStatus.PUBLISHED);
        verify(publicationRepository, never()).save(any());
    }

    @Test
    void swallowsFailuresWhenAutoUnpublishCannotBeSaved() {
        TrainingTemplatePublication publication = publication();
        when(clock.now()).thenReturn(NOW);
        when(publicationRepository.listPublished(200)).thenReturn(List.of(publication));
        when(templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());
        when(publicationRepository.save(any()))
                .thenThrow(new RuntimeException("db unavailable"));

        assertThatCode(() -> reconciler.reconcile()).doesNotThrowAnyException();
    }

    private TrainingTemplatePublication publication() {
        return TrainingTemplatePublication.publish(UUID.randomUUID(), TEMPLATE_ID, COURSE_ID,
                UUID.randomUUID(), NOW);
    }

    private TrainingTemplate template(TrainingOwnerRole role) {
        TrainingConfigSnapshot config = TrainingConfigSnapshot.of(
                TrainingLevel.PROGRESSIVE, "课题", null, new TrainingDuration(600, 1200),
                TrainingDefaults.weights(), TrainingDefaults.defaultVirtualStudents(), null);
        return TrainingTemplate.createManual(TEMPLATE_ID, UUID.randomUUID(), OWNER_ID, role,
                "模板", TrainingLevel.PROGRESSIVE, config, NOW);
    }
}
