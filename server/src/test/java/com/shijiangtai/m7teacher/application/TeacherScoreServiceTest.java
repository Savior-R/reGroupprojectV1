package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.command.SaveTeacherScoreCommand;
import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.TeacherScoreSaveView;
import com.shijiangtai.m7teacher.domain.GradingConfig;
import com.shijiangtai.m7teacher.domain.GradingConfigRepository;
import com.shijiangtai.m7teacher.domain.M7ErrorCode;
import com.shijiangtai.m7teacher.domain.M7Exception;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.m7teacher.domain.ScoringMode;
import com.shijiangtai.m7teacher.domain.TeacherScore;
import com.shijiangtai.m7teacher.domain.TeacherScoreRepository;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TeacherScoreServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID SUBMISSION_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final UUID CONFIG_ID = UUID.randomUUID();
    private static final UUID SCORE_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private GradingConfigService configService;
    @Mock
    private GradingConfigRepository configRepository;
    @Mock
    private TeacherScoreRepository teacherScoreRepository;
    @Mock
    private FinalScoreService finalScoreService;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private ClockProvider clockProvider;

    @InjectMocks
    private TeacherScoreService service;

    private final CurrentUser teacher = new CurrentUser(new AccountId(TEACHER_ID),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);

    @Test
    void rejectsUnsubmittedSubmission() {
        TaskContext context = context();
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("in_progress"), context, true));

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, Map.of(), null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.SUBMISSION_NOT_SUBMITTED);
    }

    @Test
    void rejectsScoringModeMismatch() {
        TaskContext context = context();
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.DIMENSION, false));

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.TOTAL, Map.of(), new BigDecimal("80.0"), 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
    }

    @Test
    void dimensionModeRequiresEveryPositiveWeightDimension() {
        TaskContext context = context();
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.DIMENSION, false));

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, Map.of("content", new BigDecimal("90.0")),
                        null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
    }

    @Test
    void dimensionModeRejectsUnknownOrOutOfRangeScores() {
        TaskContext context = context();
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.DIMENSION, false));

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, Map.of("unknown", new BigDecimal("90.0")),
                        null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, allDimensionsWith("101"), null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
    }

    @Test
    void createsFirstDimensionScoreAndLocksConfig() {
        TaskContext context = context();
        GradingConfig config = config(ScoringMode.DIMENSION, false);
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher)).thenReturn(config);
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID)).thenReturn(Optional.empty());
        when(clockProvider.now()).thenReturn(NOW);
        when(teacherScoreRepository.insert(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(configRepository.update(any())).thenAnswer(invocation -> invocation.getArgument(0));

        TeacherScoreSaveView view = service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, allDimensionsWith("90"), null, 0));

        assertThat(view.teacherScore().version()).isEqualTo(1);
        assertThat(view.teacherScore().teacherTotal()).isEqualByComparingTo("90.0");
        assertThat(view.teacherScore().scoringMode()).isEqualTo("dimension");
        verify(upstream).lockTask(TASK_ID);
        verify(teacherScoreRepository).insert(any());
        verify(configRepository).update(any());
        verify(finalScoreService).recompute(SUBMISSION_ID);
    }

    @Test
    void totalModeRejectsDimensionsAndRequiresTotal() {
        TaskContext context = context();
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.TOTAL, false));

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.TOTAL, Map.of("content", new BigDecimal("90.0")), null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.TOTAL, Map.of(), null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.TOTAL, Map.of(), new BigDecimal("80.0"), 0,
                        "a".repeat(1001))))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
    }

    @Test
    void createsFirstTotalScore() {
        TaskContext context = context();
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.TOTAL, true));
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID)).thenReturn(Optional.empty());
        when(clockProvider.now()).thenReturn(NOW);
        when(teacherScoreRepository.insert(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(finalScoreService.recompute(SUBMISSION_ID)).thenReturn(null);

        TeacherScoreSaveView view = service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.TOTAL, Map.of(), new BigDecimal("88.0"), 0));

        assertThat(view.teacherScore().version()).isEqualTo(1);
        assertThat(view.teacherScore().teacherTotal()).isEqualByComparingTo("88.0");
        assertThat(view.teacherScore().scoringMode()).isEqualTo("total");
        verify(configRepository, never()).update(any());
    }

    @Test
    void rejectsDuplicateInitialSaveAndStaleUpdate() {
        TaskContext context = context();
        TeacherScore existing = existingScore(1);
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.DIMENSION, true));
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.of(existing));
        when(clockProvider.now()).thenReturn(NOW);

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, allDimensionsWith("90"), null, 0)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_CONFLICT);

        assertThatThrownBy(() -> service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, allDimensionsWith("90"), null, 2)))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_CONFLICT);
    }

    @Test
    void updatesExistingScoreWhenVersionMatches() {
        TaskContext context = context();
        TeacherScore existing = existingScore(1);
        when(accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID))
                .thenReturn(new SubmissionAccess(submission("submitted"), context, true));
        when(configService.getOrCreateForUpdate(context, teacher))
                .thenReturn(config(ScoringMode.DIMENSION, true));
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.of(existing));
        when(clockProvider.now()).thenReturn(NOW);
        when(teacherScoreRepository.updateIfVersion(any(), eq(1))).thenReturn(true);
        when(finalScoreService.recompute(SUBMISSION_ID)).thenReturn(null);

        TeacherScoreSaveView view = service.save(teacher, SUBMISSION_ID,
                command(ScoringMode.DIMENSION, allDimensionsWith("95"), null, 1, "评语"));

        assertThat(view.teacherScore().version()).isEqualTo(2);
        assertThat(view.teacherScore().teacherTotal()).isEqualByComparingTo("95.0");
        assertThat(view.teacherScore().comment()).isEqualTo("评语");
        verify(teacherScoreRepository).updateIfVersion(any(), eq(1));
    }

    @Test
    void immutableDimensionsCopiesAndRejectsMutation() {
        Map<String, BigDecimal> source = new LinkedHashMap<>();
        source.put("content", new BigDecimal("90.0"));

        Map<String, BigDecimal> copy = TeacherScoreService.immutableDimensions(source);

        assertThat(copy).containsEntry("content", new BigDecimal("90.0"));
        assertThatThrownBy(() -> copy.put("x", BigDecimal.ONE))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(TeacherScoreService.immutableDimensions(null)).isEmpty();
    }

    private TaskContext context() {
        UpstreamQueryPort.Course course = new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID,
                "课程", "active", NOW.plusSeconds(3600), null);
        UpstreamQueryPort.Task task = new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free",
                "课题", "published", Map.of());
        return new TaskContext(course, task, Rubric.fromSnapshot("free", Map.of()));
    }

    private UpstreamQueryPort.Submission submission(String status) {
        return new UpstreamQueryPort.Submission(SUBMISSION_ID, TASK_ID, STUDENT_ID,
                UUID.randomUUID(), null, NOW, status);
    }

    private GradingConfig config(ScoringMode mode, boolean locked) {
        return new GradingConfig(CONFIG_ID, TASK_ID, COURSE_ID, 70, 30, mode, 1,
                locked ? NOW : null, TEACHER_ID, NOW, NOW);
    }

    private TeacherScore existingScore(int version) {
        return new TeacherScore(SCORE_ID, SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                null, ScoringMode.DIMENSION, Map.of("content", new BigDecimal("80.0")),
                new BigDecimal("80.0"), null, version, TEACHER_ID, NOW, NOW);
    }

    private SaveTeacherScoreCommand command(ScoringMode mode,
            Map<String, BigDecimal> dimensions, BigDecimal total, int version) {
        return new SaveTeacherScoreCommand(SUBMISSION_ID, mode, dimensions, total, null, version);
    }

    private SaveTeacherScoreCommand command(ScoringMode mode,
            Map<String, BigDecimal> dimensions, BigDecimal total, int version, String comment) {
        return new SaveTeacherScoreCommand(SUBMISSION_ID, mode, dimensions, total, comment, version);
    }

    private Map<String, BigDecimal> allDimensionsWith(String score) {
        BigDecimal value = new BigDecimal(score);
        return Map.of("content", value, "expression", value, "interaction", value,
                "board", value, "time", value);
    }
}
