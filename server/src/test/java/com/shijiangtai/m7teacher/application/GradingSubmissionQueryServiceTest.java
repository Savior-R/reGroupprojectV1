package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.GradingConfigView;
import com.shijiangtai.m7teacher.application.view.GradingQuery;
import com.shijiangtai.m7teacher.application.view.GradingSubmissionRow;
import com.shijiangtai.m7teacher.application.view.GradingSubmissionView;
import com.shijiangtai.m7teacher.domain.FinalScore;
import com.shijiangtai.m7teacher.domain.FinalScoreCalculator;
import com.shijiangtai.m7teacher.domain.FinalScoreRepository;
import com.shijiangtai.m7teacher.domain.FinalScoreStatus;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.m7teacher.domain.ScoringMode;
import com.shijiangtai.m7teacher.domain.TeacherScore;
import com.shijiangtai.m7teacher.domain.TeacherScoreRepository;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GradingSubmissionQueryServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID CLASS_ID = UUID.randomUUID();
    private static final UUID STUDENT_1 = UUID.randomUUID();
    private static final UUID STUDENT_2 = UUID.randomUUID();
    private static final UUID SUBMISSION_1 = UUID.randomUUID();
    private static final UUID SESSION_1 = UUID.randomUUID();
    private static final UUID SESSION_2 = UUID.randomUUID();
    private static final UUID EVAL_1 = UUID.randomUUID();
    private static final UUID SCORE_1 = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private GradingConfigService configService;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private TeacherScoreRepository teacherScoreRepository;
    @Mock
    private FinalScoreRepository finalScoreRepository;

    private GradingSubmissionQueryService service;
    private final FinalScoreCalculator calculator = new FinalScoreCalculator();

    private final CurrentUser teacher = new CurrentUser(new AccountId(TEACHER_ID),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);
    private final TaskContext context = new TaskContext(course(), task(),
            Rubric.fromSnapshot("free", Map.of()));

    @BeforeEach
    void setUp() {
        service = new GradingSubmissionQueryService(accessPolicy, configService, calculator,
                upstream, teacherScoreRepository, finalScoreRepository);
    }

    @Test
    void listProjectsRosterWithRecalculationSummaryAndFilters() {
        stubRoster();

        GradingSubmissionView view = service.list(teacher, TASK_ID,
                new GradingQuery(null, null, null, 1, 10));

        assertThat(view.taskId()).isEqualTo(TASK_ID);
        assertThat(view.courseId()).isEqualTo(COURSE_ID);
        assertThat(view.mode()).isEqualTo("free");
        assertThat(view.scoringMode()).isEqualTo("dimension");
        assertThat(view.total()).isEqualTo(2);
        assertThat(view.items()).hasSize(2);
        assertThat(view.summary().assigned()).isEqualTo(2);
        assertThat(view.summary().submitted()).isEqualTo(1);
        assertThat(view.summary().completed()).isEqualTo(1);
        assertThat(view.summary().notSubmitted()).isEqualTo(1);
        assertThat(view.summary().inProgress()).isEqualTo(1);

        GradingSubmissionRow submitted = row(view, STUDENT_1);
        assertThat(submitted.submissionId()).isEqualTo(SUBMISSION_1);
        assertThat(submitted.studentName()).isEqualTo("学生甲");
        assertThat(submitted.className()).isEqualTo("一班");
        assertThat(submitted.sessionStatus()).isEqualTo("submitted");
        assertThat(submitted.ai().status()).isEqualTo("completed");
        assertThat(submitted.teacherScore().teacherTotal()).isEqualByComparingTo("80.0");
        assertThat(submitted.finalScore().status()).isEqualTo("completed");
        assertThat(submitted.finalScore().finalTotal()).isEqualByComparingTo("87.0");
        assertThat(submitted.finalScore().computedAt()).isEqualTo(NOW);

        GradingSubmissionRow notSubmitted = row(view, STUDENT_2);
        assertThat(notSubmitted.submissionId()).isNull();
        assertThat(notSubmitted.studentName()).isEqualTo("学生乙");
        assertThat(notSubmitted.sessionId()).isEqualTo(SESSION_2);
        assertThat(notSubmitted.sessionStatus()).isEqualTo("in_progress");
        assertThat(notSubmitted.ai()).isNull();
        assertThat(notSubmitted.teacherScore()).isNull();
        assertThat(notSubmitted.finalScore()).isNull();

        GradingSubmissionView completedFilter = service.list(teacher, TASK_ID,
                new GradingQuery(CLASS_ID, "completed", "甲", 1, 10));
        assertThat(completedFilter.items()).singleElement()
                .satisfies(row -> assertThat(row.studentAccountId()).isEqualTo(STUDENT_1));

        GradingSubmissionView notSubmittedFilter = service.list(teacher, TASK_ID,
                new GradingQuery(null, "not_submitted", null, 1, 10));
        assertThat(notSubmittedFilter.items()).singleElement()
                .satisfies(row -> assertThat(row.studentAccountId()).isEqualTo(STUDENT_2));

        GradingSubmissionView inProgressFilter = service.list(teacher, TASK_ID,
                new GradingQuery(null, "in_progress", null, 1, 10));
        assertThat(inProgressFilter.items()).singleElement()
                .satisfies(row -> assertThat(row.studentAccountId()).isEqualTo(STUDENT_2));

        GradingSubmissionView pageTwo = service.list(teacher, TASK_ID,
                new GradingQuery(null, null, null, 2, 1));
        assertThat(pageTwo.items()).hasSize(1);
        assertThat(pageTwo.total()).isEqualTo(2);
        assertThat(pageTwo.page()).isEqualTo(2);
        assertThat(pageTwo.size()).isEqualTo(1);
    }

    @Test
    void exportRowsAppliesFiltersWithoutPagination() {
        stubRoster();

        GradingSubmissionQueryService.ExportRows export = service.exportRows(
                teacher, TASK_ID, CLASS_ID, "completed", "甲");

        assertThat(export.context().task().id()).isEqualTo(TASK_ID);
        assertThat(export.config().taskId()).isEqualTo(TASK_ID);
        assertThat(export.rows()).singleElement()
                .satisfies(row -> assertThat(row.studentAccountId()).isEqualTo(STUDENT_1));

        List<GradingSubmissionRow> allRows = service.exportRows(
                teacher, TASK_ID, null, null, null).rows();
        assertThat(allRows).hasSize(2);
        assertThat(service.byStudent(allRows)).containsKeys(STUDENT_1, STUDENT_2);
    }

    @Test
    void gradingQueryClampsPagination() {
        GradingQuery query = new GradingQuery(null, null, null, 0, 0);
        assertThat(query.page()).isEqualTo(1);
        assertThat(query.size()).isEqualTo(20);
        assertThat(new GradingQuery(null, null, null, 1, 1000).size()).isEqualTo(100);
    }

    private void stubRoster() {
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context);
        when(configService.get(teacher, TASK_ID)).thenReturn(configView());
        when(upstream.findAssignments(TASK_ID)).thenReturn(List.of(
                new UpstreamQueryPort.Assignment(UUID.randomUUID(), TASK_ID, STUDENT_1, CLASS_ID,
                        NOW, "active"),
                new UpstreamQueryPort.Assignment(UUID.randomUUID(), TASK_ID, STUDENT_2, CLASS_ID,
                        NOW, "active")));
        when(upstream.findSubmissionsByTask(TASK_ID)).thenReturn(List.of(
                new UpstreamQueryPort.Submission(SUBMISSION_1, TASK_ID, STUDENT_1, SESSION_1,
                        CLASS_ID, NOW, "submitted")));
        when(upstream.findSessionsByTask(TASK_ID)).thenReturn(List.of(
                new UpstreamQueryPort.Session(SESSION_2, TASK_ID, STUDENT_2, "in_progress",
                        NOW, null)));
        when(upstream.findEvaluationsBySubmissionIds(any())).thenReturn(Map.of(SUBMISSION_1,
                new UpstreamQueryPort.Evaluation(EVAL_1, SUBMISSION_1, SESSION_1, "completed",
                        new BigDecimal("90.0"), NOW, Map.of("content", new BigDecimal("90.0")),
                        null, null)));
        when(teacherScoreRepository.findBySubmissionIds(any())).thenReturn(Map.of(SUBMISSION_1,
                teacherScore()));
        when(finalScoreRepository.findBySubmissionIds(any())).thenReturn(Map.of(SUBMISSION_1,
                storedFinalScore()));
        when(upstream.findAccounts(any())).thenReturn(Map.of(
                STUDENT_1, new UpstreamQueryPort.Account(STUDENT_1, "学生甲", CLASS_ID, SCHOOL_ID),
                STUDENT_2, new UpstreamQueryPort.Account(STUDENT_2, "学生乙", CLASS_ID, SCHOOL_ID)));
        when(upstream.findCourseStudentStatuses(eq(COURSE_ID), any())).thenReturn(Map.of(
                STUDENT_1, "active", STUDENT_2, "active"));
        when(upstream.findClassNames(any())).thenReturn(Map.of(CLASS_ID, "一班"));
    }

    private GradingSubmissionRow row(GradingSubmissionView view, UUID studentId) {
        return view.items().stream()
                .filter(row -> row.studentAccountId().equals(studentId))
                .findFirst()
                .orElseThrow();
    }

    private UpstreamQueryPort.Course course() {
        return new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程", "active",
                NOW.plusSeconds(3600), null);
    }

    private UpstreamQueryPort.Task task() {
        return new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题", "published",
                Map.of());
    }

    private GradingConfigView configView() {
        Map<String, Integer> weights = Map.of("content", 30, "expression", 20,
                "interaction", 20, "board", 15, "time", 15);
        return new GradingConfigView(TASK_ID, COURSE_ID, "free",
                List.of("content", "expression", "interaction", "board", "time"),
                weights, 70, 30, "dimension", 1, null, true, false);
    }

    private TeacherScore teacherScore() {
        return new TeacherScore(SCORE_1, SUBMISSION_1, TASK_ID, COURSE_ID, STUDENT_1,
                CLASS_ID, ScoringMode.DIMENSION, Map.of("content", new BigDecimal("80.0")),
                new BigDecimal("80.0"), null, 1, TEACHER_ID, NOW, NOW);
    }

    private FinalScore storedFinalScore() {
        return new FinalScore(SUBMISSION_1, TASK_ID, COURSE_ID, STUDENT_1, EVAL_1, SCORE_1,
                new BigDecimal("90.0"), new BigDecimal("80.0"), new BigDecimal("87.0"),
                Map.of("content", new BigDecimal("87.0")), FinalScoreStatus.COMPLETED,
                CLASS_ID, 1, null, null, NOW);
    }
}
