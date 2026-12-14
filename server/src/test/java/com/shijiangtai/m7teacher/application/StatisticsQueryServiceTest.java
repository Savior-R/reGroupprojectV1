package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.CourseStatsView;
import com.shijiangtai.m7teacher.application.view.DimensionStat;
import com.shijiangtai.m7teacher.application.view.TaskStatsView;
import com.shijiangtai.m7teacher.domain.FinalScore;
import com.shijiangtai.m7teacher.domain.FinalScoreRepository;
import com.shijiangtai.m7teacher.domain.FinalScoreStatus;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StatisticsQueryServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_1 = UUID.randomUUID();
    private static final UUID TASK_2 = UUID.randomUUID();
    private static final UUID DRAFT_TASK = UUID.randomUUID();
    private static final UUID CLASS_A = UUID.randomUUID();
    private static final UUID CLASS_B = UUID.randomUUID();
    private static final UUID STUDENT_1 = UUID.randomUUID();
    private static final UUID STUDENT_2 = UUID.randomUUID();
    private static final UUID STUDENT_3 = UUID.randomUUID();
    private static final UUID STUDENT_4 = UUID.randomUUID();
    private static final UUID STUDENT_5 = UUID.randomUUID();
    private static final UUID STUDENT_6 = UUID.randomUUID();
    private static final UUID SUB_1 = UUID.randomUUID();
    private static final UUID SUB_2 = UUID.randomUUID();
    private static final UUID SUB_3 = UUID.randomUUID();
    private static final UUID SUB_5 = UUID.randomUUID();
    private static final UUID SUB_6 = UUID.randomUUID();
    private static final UUID SUB_T2 = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private FinalScoreRepository finalScoreRepository;

    private StatisticsQueryService service;

    private final CurrentUser teacher = new CurrentUser(new AccountId(TEACHER_ID),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);

    @BeforeEach
    void setUp() {
        service = new StatisticsQueryService(accessPolicy, upstream, finalScoreRepository);
    }

    @Test
    void taskStatsAggregatesStatusesAndDimensions() {
        when(accessPolicy.requireTeacherTask(teacher, TASK_1))
                .thenReturn(new TaskContext(course(), task(TASK_1, "published", "free"),
                        Rubric.fromSnapshot("free", Map.of())));
        when(upstream.findAssignments(TASK_1)).thenReturn(List.of(
                assignment(TASK_1, STUDENT_1, CLASS_A),
                assignment(TASK_1, STUDENT_2, CLASS_A),
                assignment(TASK_1, STUDENT_3, CLASS_B),
                assignment(TASK_1, STUDENT_4, CLASS_A),
                assignment(TASK_1, STUDENT_5, CLASS_A),
                assignment(TASK_1, STUDENT_6, CLASS_A)));
        when(upstream.findSubmissionsByTask(TASK_1)).thenReturn(List.of(
                submission(SUB_1, TASK_1, STUDENT_1, CLASS_A),
                submission(SUB_2, TASK_1, STUDENT_2, CLASS_A),
                submission(SUB_3, TASK_1, STUDENT_3, CLASS_B),
                submission(SUB_5, TASK_1, STUDENT_5, CLASS_A),
                submission(SUB_6, TASK_1, STUDENT_6, CLASS_A)));
        when(upstream.findSessionsByTask(TASK_1)).thenReturn(List.of(
                new UpstreamQueryPort.Session(UUID.randomUUID(), TASK_1, STUDENT_4,
                        "in_progress", NOW, null)));
        when(finalScoreRepository.findBySubmissionIds(any())).thenReturn(Map.of(
                SUB_1, completed(SUB_1, TASK_1, STUDENT_1, "90.0",
                        Map.of("content", new BigDecimal("80.0"),
                                "expression", new BigDecimal("70.0")), CLASS_A),
                SUB_2, completed(SUB_2, TASK_1, STUDENT_2, "70.0",
                        Map.of("content", new BigDecimal("60.0"),
                                "expression", new BigDecimal("50.0")), CLASS_A),
                SUB_3, pending(SUB_3, TASK_1, STUDENT_3, FinalScoreStatus.PENDING_TEACHER, CLASS_B),
                SUB_6, pending(SUB_6, TASK_1, STUDENT_6, FinalScoreStatus.AI_FAILED, CLASS_A)));
        when(upstream.findAccounts(any())).thenReturn(accounts());

        TaskStatsView view = service.taskStats(teacher, TASK_1, null);

        assertThat(view.taskId()).isEqualTo(TASK_1);
        assertThat(view.courseId()).isEqualTo(COURSE_ID);
        assertThat(view.summary().assigned()).isEqualTo(6);
        assertThat(view.summary().submitted()).isEqualTo(5);
        assertThat(view.summary().notSubmitted()).isEqualTo(1);
        assertThat(view.summary().completed()).isEqualTo(2);
        assertThat(view.summary().pendingAi()).isEqualTo(1);
        assertThat(view.summary().pendingTeacher()).isEqualTo(1);
        assertThat(view.summary().aiFailed()).isEqualTo(1);
        assertThat(view.summary().inProgress()).isEqualTo(1);
        assertThat(view.summary().averageFinal()).isEqualByComparingTo("80.0");
        assertThat(view.sampleSufficient()).isFalse();
        assertThat(view.dimensions()).hasSize(5);
        assertThat(view.dimensions()).filteredOn(stat -> stat.dimension().equals("content"))
                .singleElement().satisfies(stat -> {
                    assertThat(stat.average()).isEqualByComparingTo("70.0");
                    assertThat(stat.sampleCount()).isEqualTo(2);
                    assertThat(stat.weak()).isFalse();
                });
        assertThat(view.dimensions()).filteredOn(stat -> stat.dimension().equals("expression"))
                .singleElement().satisfies(stat -> {
                    assertThat(stat.average()).isEqualByComparingTo("60.0");
                    assertThat(stat.weak()).isFalse();
                });
        assertThat(view.dimensions()).filteredOn(stat -> stat.dimension().equals("time"))
                .singleElement().satisfies(stat -> {
                    assertThat(stat.average()).isNull();
                    assertThat(stat.sampleCount()).isZero();
                });
        assertThat(view.weakDimensions()).containsExactly("expression", "content");

        TaskStatsView classFiltered = service.taskStats(teacher, TASK_1, CLASS_B);
        assertThat(classFiltered.summary().assigned()).isEqualTo(1);
        assertThat(classFiltered.summary().submitted()).isEqualTo(1);
        assertThat(classFiltered.summary().pendingTeacher()).isEqualTo(1);
        assertThat(classFiltered.summary().completed()).isZero();
        assertThat(classFiltered.summary().averageFinal()).isNull();
        assertThat(classFiltered.weakDimensions()).isEmpty();
    }

    @Test
    void courseStatsSkipsDraftTasksAndPoolsCompletedScores() {
        when(accessPolicy.requireTeacherCourse(teacher, COURSE_ID))
                .thenReturn(new TaskContext(course(), null, null));
        when(upstream.findTasksByCourse(COURSE_ID)).thenReturn(List.of(
                task(TASK_1, "published", "free"),
                task(DRAFT_TASK, "draft", "free"),
                task(TASK_2, "closed", "interview")));
        when(upstream.findAssignments(TASK_1)).thenReturn(List.of(
                assignment(TASK_1, STUDENT_1, CLASS_A),
                assignment(TASK_1, STUDENT_2, CLASS_A)));
        when(upstream.findSubmissionsByTask(TASK_1))
                .thenReturn(List.of(submission(SUB_1, TASK_1, STUDENT_1, CLASS_A)));
        when(upstream.findAssignments(TASK_2))
                .thenReturn(List.of(assignment(TASK_2, STUDENT_1, CLASS_A)));
        when(upstream.findSubmissionsByTask(TASK_2))
                .thenReturn(List.of(submission(SUB_T2, TASK_2, STUDENT_1, CLASS_A)));
        when(finalScoreRepository.findBySubmissionIds(any()))
                .thenReturn(Map.of(SUB_1, completed(SUB_1, TASK_1, STUDENT_1, "80.0",
                        Map.of(), CLASS_A)))
                .thenReturn(Map.of(SUB_T2, completed(SUB_T2, TASK_2, STUDENT_1, "60.0",
                        Map.of(), CLASS_A)));
        when(upstream.findAccounts(any())).thenReturn(accounts());

        CourseStatsView view = service.courseStats(teacher, COURSE_ID, null);

        assertThat(view.courseId()).isEqualTo(COURSE_ID);
        assertThat(view.summary().tasks()).isEqualTo(2);
        assertThat(view.summary().assigned()).isEqualTo(3);
        assertThat(view.summary().submitted()).isEqualTo(2);
        assertThat(view.summary().completed()).isEqualTo(2);
        assertThat(view.summary().averageFinal()).isEqualByComparingTo("70.0");
        assertThat(view.tasks()).hasSize(2);
        assertThat(view.tasks().get(0).taskId()).isEqualTo(TASK_1);
        assertThat(view.tasks().get(0).assigned()).isEqualTo(2);
        assertThat(view.tasks().get(0).submitted()).isEqualTo(1);
        assertThat(view.tasks().get(0).completed()).isEqualTo(1);
        assertThat(view.tasks().get(0).averageFinal()).isEqualByComparingTo("80.0");
        assertThat(view.tasks().get(1).taskId()).isEqualTo(TASK_2);
        assertThat(view.tasks().get(1).averageFinal()).isEqualByComparingTo("60.0");
    }

    private Map<UUID, UpstreamQueryPort.Account> accounts() {
        return Map.of(
                STUDENT_1, new UpstreamQueryPort.Account(STUDENT_1, "甲", CLASS_A, SCHOOL_ID),
                STUDENT_2, new UpstreamQueryPort.Account(STUDENT_2, "乙", CLASS_A, SCHOOL_ID),
                STUDENT_3, new UpstreamQueryPort.Account(STUDENT_3, "丙", CLASS_B, SCHOOL_ID),
                STUDENT_4, new UpstreamQueryPort.Account(STUDENT_4, "丁", CLASS_A, SCHOOL_ID),
                STUDENT_5, new UpstreamQueryPort.Account(STUDENT_5, "戊", CLASS_A, SCHOOL_ID),
                STUDENT_6, new UpstreamQueryPort.Account(STUDENT_6, "己", CLASS_A, SCHOOL_ID));
    }

    private UpstreamQueryPort.Course course() {
        return new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程", "active",
                NOW.plusSeconds(3600), null);
    }

    private UpstreamQueryPort.Task task(UUID taskId, String status, String mode) {
        return new UpstreamQueryPort.Task(taskId, COURSE_ID, mode, "课题", status, Map.of());
    }

    private UpstreamQueryPort.Assignment assignment(UUID taskId, UUID studentId, UUID classId) {
        return new UpstreamQueryPort.Assignment(UUID.randomUUID(), taskId, studentId, classId,
                NOW, "active");
    }

    private UpstreamQueryPort.Submission submission(UUID submissionId, UUID taskId,
            UUID studentId, UUID classId) {
        return new UpstreamQueryPort.Submission(submissionId, taskId, studentId,
                UUID.randomUUID(), classId, NOW, "submitted");
    }

    private FinalScore completed(UUID submissionId, UUID taskId, UUID studentId, String total,
            Map<String, BigDecimal> dimensions, UUID classId) {
        return new FinalScore(submissionId, taskId, COURSE_ID, studentId, null, null, null,
                new BigDecimal(total), new BigDecimal(total), dimensions,
                FinalScoreStatus.COMPLETED, classId, 1, null, null, NOW);
    }

    private FinalScore pending(UUID submissionId, UUID taskId, UUID studentId,
            FinalScoreStatus status, UUID classId) {
        return new FinalScore(submissionId, taskId, COURSE_ID, studentId, null, null, null,
                null, null, Map.of(), status, classId, 1, null, null, NOW);
    }
}
