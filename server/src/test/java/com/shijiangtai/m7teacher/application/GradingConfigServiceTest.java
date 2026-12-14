package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.command.UpdateGradingConfigCommand;
import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.ClearScoresView;
import com.shijiangtai.m7teacher.application.view.GradingConfigView;
import com.shijiangtai.m7teacher.domain.GradingConfig;
import com.shijiangtai.m7teacher.domain.GradingConfigRepository;
import com.shijiangtai.m7teacher.domain.M7ErrorCode;
import com.shijiangtai.m7teacher.domain.M7Exception;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.m7teacher.domain.ScoringMode;
import com.shijiangtai.m7teacher.domain.TeacherScoreRepository;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class GradingConfigServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID CONFIG_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private GradingConfigRepository configRepository;
    @Mock
    private TeacherScoreRepository teacherScoreRepository;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private FinalScoreService finalScoreService;
    @Mock
    private ClockProvider clockProvider;

    @InjectMocks
    private GradingConfigService service;

    private final CurrentUser teacher = new CurrentUser(new AccountId(USER_ID),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);

    @Test
    void getLazilyCreatesDefaultForActiveCourse() {
        TaskContext context = context(false);
        GradingConfig created = config(1, false, 70, 30, ScoringMode.DIMENSION);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.empty());
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);
        when(configRepository.insertIfAbsent(any())).thenReturn(Optional.of(created));

        GradingConfigView view = service.get(teacher, TASK_ID);

        assertThat(view.aiWeight()).isEqualTo(70);
        assertThat(view.teacherWeight()).isEqualTo(30);
        assertThat(view.scoringMode()).isEqualTo("dimension");
        assertThat(view.configVersion()).isEqualTo(1);
        assertThat(view.hasScores()).isFalse();
        assertThat(view.canEdit()).isTrue();
        verify(configRepository).insertIfAbsent(any());
    }

    @Test
    void getDoesNotPersistDefaultForArchivedCourse() {
        TaskContext context = context(true);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.empty());
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);

        GradingConfigView view = service.get(teacher, TASK_ID);

        assertThat(view.configVersion()).isEqualTo(1);
        assertThat(view.canEdit()).isFalse();
        verify(configRepository, never()).insertIfAbsent(any());
    }

    @Test
    void getUsesExistingConfigAndReportsScores() {
        TaskContext context = context(false);
        GradingConfig existing = config(2, true, 60, 40, ScoringMode.TOTAL);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(existing));
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(3L);

        GradingConfigView view = service.get(teacher, TASK_ID);

        assertThat(view.configVersion()).isEqualTo(2);
        assertThat(view.aiWeight()).isEqualTo(60);
        assertThat(view.teacherWeight()).isEqualTo(40);
        assertThat(view.scoringMode()).isEqualTo("total");
        assertThat(view.hasScores()).isTrue();
        assertThat(view.canEdit()).isFalse();
    }

    @Test
    void updateCreatesFirstVersion() {
        TaskContext context = context(false);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.empty());
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);
        when(configRepository.insert(any())).thenAnswer(invocation -> invocation.getArgument(0));

        GradingConfigView view = service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 1));

        assertThat(view.aiWeight()).isEqualTo(60);
        assertThat(view.teacherWeight()).isEqualTo(40);
        assertThat(view.scoringMode()).isEqualTo("total");
        assertThat(view.configVersion()).isEqualTo(1);
        verify(upstream).lockTask(TASK_ID);
        verify(configRepository).insert(any());
        verify(finalScoreService).recomputeTask(TASK_ID);
    }

    @Test
    void updateRejectsVersionMismatchForMissingConfig() {
        TaskContext context = context(false);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.empty());
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);

        assertThatThrownBy(() -> service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 2)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_VERSION_CONFLICT);

        verify(configRepository, never()).insert(any());
    }

    @Test
    void updateRejectsStaleVersionForExistingConfig() {
        TaskContext context = context(false);
        GradingConfig existing = config(2, false, 70, 30, ScoringMode.DIMENSION);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(existing));
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);

        assertThatThrownBy(() -> service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 1)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_VERSION_CONFLICT);
    }

    @Test
    void updateRejectsLockedOrScoredConfig() {
        TaskContext context = context(false);
        GradingConfig locked = config(2, true, 70, 30, ScoringMode.DIMENSION);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(locked));
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);

        assertThatThrownBy(() -> service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 2)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_LOCKED);

        GradingConfig scored = config(2, false, 70, 30, ScoringMode.DIMENSION);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(scored));
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(1L);
        assertThatThrownBy(() -> service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 2)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_LOCKED);
    }

    @Test
    void updateExistingSucceedsAndRecomputes() {
        TaskContext context = context(false);
        GradingConfig existing = config(2, false, 70, 30, ScoringMode.DIMENSION);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(existing));
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);
        when(configRepository.update(any())).thenAnswer(invocation -> invocation.getArgument(0));

        GradingConfigView view = service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 2));

        assertThat(view.configVersion()).isEqualTo(3);
        assertThat(view.scoringMode()).isEqualTo("total");
        verify(configRepository).update(any());
        verify(finalScoreService).recomputeTask(TASK_ID);
    }

    @Test
    void updateTranslatesInsertRaceToVersionConflict() {
        TaskContext context = context(false);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.empty());
        when(teacherScoreRepository.countByTaskId(TASK_ID)).thenReturn(0L);
        when(clockProvider.now()).thenReturn(NOW);
        when(configRepository.insert(any()))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatThrownBy(() -> service.update(teacher, TASK_ID,
                new UpdateGradingConfigCommand(60, 40, ScoringMode.TOTAL, 1)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.GRADING_CONFIG_VERSION_CONFLICT);
    }

    @Test
    void clearScoresRequiresConfirmation() {
        TaskContext context = context(false);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);

        assertThatThrownBy(() -> service.clearScores(teacher, TASK_ID, false))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.VALIDATION_ERROR);

        verify(teacherScoreRepository, never()).deleteByTaskId(any());
    }

    @Test
    void clearScoresDeletesUnlocksAndRecomputes() {
        TaskContext context = context(false);
        GradingConfig locked = config(2, true, 70, 30, ScoringMode.DIMENSION);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(teacherScoreRepository.deleteByTaskId(TASK_ID)).thenReturn(3);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(locked));
        when(clockProvider.now()).thenReturn(NOW);
        when(configRepository.update(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(finalScoreService.recomputeTask(TASK_ID)).thenReturn(2);

        ClearScoresView view = service.clearScores(teacher, TASK_ID, true);

        assertThat(view.deletedCount()).isEqualTo(3);
        assertThat(view.unlocked()).isTrue();
        assertThat(view.recomputed()).isEqualTo(2);
        verify(upstream).lockTask(TASK_ID);
        verify(configRepository).update(any());
    }

    @Test
    void effectiveConfigUsesStoredOrDefaultConfig() {
        TaskContext context = context(false);
        GradingConfig existing = config(2, false, 60, 40, ScoringMode.TOTAL);
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(existing));
        assertThat(service.effectiveConfig(context)).isSameAs(existing);

        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.empty());
        when(clockProvider.now()).thenReturn(NOW);
        GradingConfig fallback = service.effectiveConfig(context);
        assertThat(fallback.aiWeight()).isEqualTo(70);
        assertThat(fallback.teacherWeight()).isEqualTo(30);
        assertThat(fallback.configVersion()).isEqualTo(1);
    }

    private TaskContext context(boolean archived) {
        UpstreamQueryPort.Course course = new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID,
                "课程", archived ? "archived" : "active", NOW.plusSeconds(3600),
                archived ? NOW : null);
        UpstreamQueryPort.Task task = new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free",
                "课题", "published", Map.of());
        return new TaskContext(course, task, Rubric.fromSnapshot("free", Map.of()));
    }

    private GradingConfig config(int version, boolean locked, int aiWeight, int teacherWeight,
            ScoringMode mode) {
        return new GradingConfig(CONFIG_ID, TASK_ID, COURSE_ID, aiWeight, teacherWeight, mode,
                version, locked ? NOW : null, USER_ID, NOW, NOW);
    }
}
