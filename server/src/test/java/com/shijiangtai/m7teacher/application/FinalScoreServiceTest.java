package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.domain.FinalScore;
import com.shijiangtai.m7teacher.domain.FinalScoreCalculator;
import com.shijiangtai.m7teacher.domain.FinalScoreRepository;
import com.shijiangtai.m7teacher.domain.FinalScoreStatus;
import com.shijiangtai.m7teacher.domain.GradingConfig;
import com.shijiangtai.m7teacher.domain.GradingConfigRepository;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.m7teacher.domain.ScoringMode;
import com.shijiangtai.m7teacher.domain.TeacherScoreRepository;
import com.shijiangtai.shared.application.ClockProvider;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FinalScoreServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID SUBMISSION_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID CLASS_ID = UUID.randomUUID();
    private static final UUID EVALUATION_ID = UUID.randomUUID();
    private static final UUID CONFIG_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private FinalScoreRepository finalScoreRepository;
    @Mock
    private TeacherScoreRepository teacherScoreRepository;
    @Mock
    private GradingConfigRepository configRepository;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private ClockProvider clockProvider;
    @Spy
    private FinalScoreCalculator calculator = new FinalScoreCalculator();

    @InjectMocks
    private FinalScoreService service;

    @Test
    void recomputeReturnsNullWhenSubmissionIsMissing() {
        when(upstream.findSubmission(SUBMISSION_ID)).thenReturn(Optional.empty());

        assertThat(service.recompute(SUBMISSION_ID)).isNull();
    }

    @Test
    void recomputePersistsCompletedScore() {
        when(upstream.findSubmission(SUBMISSION_ID)).thenReturn(Optional.of(submission()));
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task()));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course()));
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(config(100, 0, 1)));
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.empty());
        when(upstream.findEvaluationBySubmission(SUBMISSION_ID))
                .thenReturn(Optional.of(evaluation("completed", new BigDecimal("90.0"),
                        NOW)));
        when(finalScoreRepository.findBySubmissionId(SUBMISSION_ID)).thenReturn(Optional.empty());
        when(clockProvider.now()).thenReturn(NOW);
        when(finalScoreRepository.upsert(any())).thenAnswer(invocation -> invocation.getArgument(0));

        FinalScore saved = service.recompute(SUBMISSION_ID);

        assertThat(saved.status()).isEqualTo(FinalScoreStatus.COMPLETED);
        assertThat(saved.finalTotal()).isEqualByComparingTo("90.0");
        assertThat(saved.aiTotal()).isEqualByComparingTo("90.0");
        assertThat(saved.teacherTotal()).isNull();
        assertThat(saved.configVersion()).isEqualTo(1);
        assertThat(saved.classIdSnapshot()).isEqualTo(CLASS_ID);
    }

    @Test
    void recomputeTaskReturnsZeroWhenThereAreNoSubmissions() {
        when(upstream.findSubmissionsByTask(TASK_ID)).thenReturn(List.of());

        assertThat(service.recomputeTask(TASK_ID)).isZero();
    }

    @Test
    void previewReturnsPendingWhenUpstreamRowsAreMissing() {
        SubmissionAccess access = new SubmissionAccess(submission(), context(), true);
        when(upstream.findSubmission(SUBMISSION_ID)).thenReturn(Optional.empty());

        var result = service.preview(access);

        assertThat(result.status()).isEqualTo(FinalScoreStatus.PENDING_AI);
        assertThat(result.errorCode()).isEqualTo("DATA_INCONSISTENT");
    }

    @Test
    void staleIsTrueWhenNoFinalScoreExists() {
        when(finalScoreRepository.findBySubmissionId(SUBMISSION_ID)).thenReturn(Optional.empty());

        assertThat(service.stale(SUBMISSION_ID)).isTrue();
    }

    @Test
    void staleIsFalseWhenSubmissionDisappeared() {
        when(finalScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.of(finalScore(1, NOW)));
        when(upstream.findSubmission(SUBMISSION_ID)).thenReturn(Optional.empty());

        assertThat(service.stale(SUBMISSION_ID)).isFalse();
    }

    @Test
    void staleIsTrueWhenConfigVersionChanged() {
        when(finalScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.of(finalScore(1, NOW)));
        when(upstream.findSubmission(SUBMISSION_ID)).thenReturn(Optional.of(submission()));
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task()));
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(config(70, 30, 2)));

        assertThat(service.stale(SUBMISSION_ID)).isTrue();
    }

    @Test
    void staleIsTrueWhenEvaluationCompletedAfterScore() {
        when(finalScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.of(finalScore(1, NOW)));
        when(upstream.findSubmission(SUBMISSION_ID)).thenReturn(Optional.of(submission()));
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task()));
        when(configRepository.findByTaskId(TASK_ID)).thenReturn(Optional.of(config(70, 30, 1)));
        when(upstream.findEvaluationBySubmission(SUBMISSION_ID))
                .thenReturn(Optional.of(evaluation("completed", new BigDecimal("90.0"),
                        NOW.plusSeconds(60))));

        assertThat(service.stale(SUBMISSION_ID)).isTrue();
    }

    private TaskContext context() {
        return new TaskContext(course(), task(), Rubric.fromSnapshot("free", Map.of()));
    }

    private UpstreamQueryPort.Course course() {
        return new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程", "active",
                NOW.plusSeconds(3600), null);
    }

    private UpstreamQueryPort.Task task() {
        return new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题", "published",
                Map.of());
    }

    private UpstreamQueryPort.Submission submission() {
        return new UpstreamQueryPort.Submission(SUBMISSION_ID, TASK_ID, STUDENT_ID,
                SESSION_ID, CLASS_ID, NOW, "submitted");
    }

    private UpstreamQueryPort.Evaluation evaluation(String status, BigDecimal total,
            Instant completedAt) {
        return new UpstreamQueryPort.Evaluation(EVALUATION_ID, SUBMISSION_ID, SESSION_ID,
                status, total, completedAt, Map.of("content", total), null, null);
    }

    private GradingConfig config(int aiWeight, int teacherWeight, int version) {
        return new GradingConfig(CONFIG_ID, TASK_ID, COURSE_ID, aiWeight, teacherWeight,
                ScoringMode.DIMENSION, version, null, TASK_ID, NOW, NOW);
    }

    private FinalScore finalScore(int configVersion, Instant computedAt) {
        return new FinalScore(SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                EVALUATION_ID, null, new BigDecimal("90.0"), null, new BigDecimal("90.0"),
                Map.of("content", new BigDecimal("90.0")), FinalScoreStatus.COMPLETED,
                CLASS_ID, configVersion, null, null, computedAt);
    }
}
