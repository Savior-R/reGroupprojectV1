package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.StudentResultDetailView;
import com.shijiangtai.m7teacher.application.view.StudentResultListView;
import com.shijiangtai.m7teacher.application.view.StudentResultRow;
import com.shijiangtai.m7teacher.domain.FinalScore;
import com.shijiangtai.m7teacher.domain.FinalScoreRepository;
import com.shijiangtai.m7teacher.domain.FinalScoreResult;
import com.shijiangtai.m7teacher.domain.FinalScoreStatus;
import com.shijiangtai.m7teacher.domain.M7ErrorCode;
import com.shijiangtai.m7teacher.domain.M7Exception;
import com.shijiangtai.m7teacher.domain.Rubric;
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
class StudentResultQueryServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID SUBMISSION_ID = UUID.randomUUID();
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID EVALUATION_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private FinalScoreService finalScoreService;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private FinalScoreRepository finalScoreRepository;
    @Mock
    private TeacherScoreRepository teacherScoreRepository;

    private StudentResultQueryService service;

    private final CurrentUser student = user(STUDENT_ID, AccountType.STUDENT);
    private final CurrentUser teacher = user(UUID.randomUUID(), AccountType.TEACHER);
    private final CurrentUser admin = user(UUID.randomUUID(), AccountType.ADMIN);

    @BeforeEach
    void setUp() {
        service = new StudentResultQueryService(accessPolicy, finalScoreService, upstream,
                finalScoreRepository, teacherScoreRepository);
    }

    @Test
    void listRejectsAdminAndTeacher() {
        assertThatThrownBy(() -> service.list(admin, 1, 10))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);
        assertThatThrownBy(() -> service.list(teacher, 1, 10))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);
    }

    @Test
    void listProjectsStatusesAndPaginatesNewestFirst() {
        UUID submission1 = UUID.randomUUID();
        UUID submission2 = UUID.randomUUID();
        UUID submission3 = UUID.randomUUID();
        UUID submission4 = UUID.randomUUID();
        UUID task1 = UUID.randomUUID();
        UUID task2 = UUID.randomUUID();
        UUID task3 = UUID.randomUUID();
        UUID task4 = UUID.randomUUID();
        UUID course1 = UUID.randomUUID();
        UUID course2 = UUID.randomUUID();
        UUID course3 = UUID.randomUUID();
        when(upstream.findSubmissionsByStudent(STUDENT_ID)).thenReturn(List.of(
                submission(submission1, task1, NOW.minusSeconds(1)),
                submission(submission2, task2, NOW.minusSeconds(2)),
                submission(submission3, task3, NOW.minusSeconds(3)),
                submission(submission4, task4, NOW.minusSeconds(4))));
        when(upstream.findTask(task1)).thenReturn(Optional.of(task(task1, course1, "语文试讲")));
        when(upstream.findTask(task2)).thenReturn(Optional.of(task(task2, course2, "数学试讲")));
        when(upstream.findTask(task3)).thenReturn(Optional.of(task(task3, course3, "英语试讲")));
        when(upstream.findTask(task4)).thenReturn(Optional.empty());
        when(upstream.findCourse(course1)).thenReturn(Optional.of(course(course1, "语文教学论")));
        when(upstream.findCourse(course2)).thenReturn(Optional.of(course(course2, "数学教学论")));
        when(upstream.findCourse(course3)).thenReturn(Optional.empty());
        when(finalScoreRepository.findBySubmissionId(submission1))
                .thenReturn(Optional.of(completedFinal(submission1, task1, "90.0")));
        when(finalScoreRepository.findBySubmissionId(submission2)).thenReturn(Optional.empty());
        when(finalScoreRepository.findBySubmissionId(submission3)).thenReturn(Optional.empty());
        when(finalScoreService.preview(any())).thenReturn(FinalScoreResult.pending(
                FinalScoreStatus.PENDING_TEACHER, new BigDecimal("85.0"), null, null, null));

        StudentResultListView firstPage = service.list(student, 0, 2);

        assertThat(firstPage.total()).isEqualTo(3);
        assertThat(firstPage.page()).isEqualTo(1);
        assertThat(firstPage.size()).isEqualTo(2);
        assertThat(firstPage.items()).hasSize(2);
        StudentResultRow first = firstPage.items().get(0);
        assertThat(first.submissionId()).isEqualTo(submission1);
        assertThat(first.taskId()).isEqualTo(task1);
        assertThat(first.taskTitle()).isEqualTo("语文试讲");
        assertThat(first.courseName()).isEqualTo("语文教学论");
        assertThat(first.status()).isEqualTo("completed");
        assertThat(first.finalTotal()).isEqualByComparingTo("90.0");
        StudentResultRow second = firstPage.items().get(1);
        assertThat(second.submissionId()).isEqualTo(submission2);
        assertThat(second.status()).isEqualTo("pending_teacher");
        assertThat(second.finalTotal()).isNull();

        StudentResultListView secondPage = service.list(student, 2, 2);
        assertThat(secondPage.items()).singleElement().satisfies(row -> {
            assertThat(row.submissionId()).isEqualTo(submission3);
            assertThat(row.courseName()).isEmpty();
            assertThat(row.status()).isEqualTo("pending_ai");
        });
    }

    @Test
    void listFallsBackToAiFailedWhenPreviewThrows() {
        when(upstream.findSubmissionsByStudent(STUDENT_ID))
                .thenReturn(List.of(submission(SUBMISSION_ID, TASK_ID, NOW)));
        when(upstream.findTask(TASK_ID))
                .thenReturn(Optional.of(task(TASK_ID, COURSE_ID, "课题")));
        when(upstream.findCourse(COURSE_ID))
                .thenReturn(Optional.of(course(COURSE_ID, "课程")));
        when(finalScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.empty());
        when(finalScoreService.preview(any()))
                .thenThrow(new M7Exception(M7ErrorCode.DATA_INCONSISTENT, "bad data"));

        StudentResultListView view = service.list(student, 1, 10);

        assertThat(view.items()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo("ai_failed");
            assertThat(row.finalTotal()).isNull();
        });
    }

    @Test
    void detailReturnsCompletedResultWithCommentAndLinks() {
        TaskContext context = new TaskContext(course(COURSE_ID, "课程"),
                task(TASK_ID, COURSE_ID, "课题"), Rubric.fromSnapshot("free", Map.of()));
        SubmissionAccess access = new SubmissionAccess(
                submission(SUBMISSION_ID, TASK_ID, NOW), context, false);
        when(accessPolicy.requireSubmissionViewer(student, SUBMISSION_ID)).thenReturn(access);
        when(finalScoreService.preview(access)).thenReturn(new FinalScoreResult(
                FinalScoreStatus.COMPLETED, new BigDecimal("90.0"), new BigDecimal("80.0"),
                new BigDecimal("87.0"), Map.of("content", new BigDecimal("87.0")), null, null));
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.of(teacherScore()));
        when(upstream.findEvaluationBySubmission(SUBMISSION_ID))
                .thenReturn(Optional.of(evaluation()));

        StudentResultDetailView view = service.detail(student, SUBMISSION_ID);

        assertThat(view.submissionId()).isEqualTo(SUBMISSION_ID);
        assertThat(view.taskId()).isEqualTo(TASK_ID);
        assertThat(view.sessionId()).isEqualTo(SESSION_ID);
        assertThat(view.taskTitle()).isEqualTo("课题");
        assertThat(view.courseName()).isEqualTo("课程");
        assertThat(view.status()).isEqualTo("completed");
        assertThat(view.aiTotal()).isEqualByComparingTo("90.0");
        assertThat(view.teacherTotal()).isEqualByComparingTo("80.0");
        assertThat(view.finalTotal()).isEqualByComparingTo("87.0");
        assertThat(view.finalDimensions()).containsEntry("content", new BigDecimal("87.0"));
        assertThat(view.teacherComment()).isEqualTo("不错");
        assertThat(view.aiReportUrl()).isEqualTo("/api/v1/evaluations/" + EVALUATION_ID + "/report");
        assertThat(view.replayUrl()).isEqualTo("/api/v1/sessions/" + SESSION_ID + "/replay");
        assertThat(view.errorCode()).isNull();
        assertThat(view.errorMessage()).isNull();
    }

    @Test
    void detailHidesScoresForPendingTeacherAndExposesFailureReason() {
        TaskContext context = new TaskContext(course(COURSE_ID, "课程"),
                task(TASK_ID, COURSE_ID, "课题"), Rubric.fromSnapshot("free", Map.of()));
        SubmissionAccess access = new SubmissionAccess(
                submission(SUBMISSION_ID, TASK_ID, NOW), context, false);
        when(accessPolicy.requireSubmissionViewer(student, SUBMISSION_ID)).thenReturn(access);
        when(finalScoreService.preview(access)).thenReturn(
                FinalScoreResult.pending(FinalScoreStatus.PENDING_TEACHER,
                        new BigDecimal("90.0"), null, null, null),
                FinalScoreResult.pending(FinalScoreStatus.AI_FAILED, null, null,
                        "EVALUATION_FAILED", "模型失败"));
        when(teacherScoreRepository.findBySubmissionId(SUBMISSION_ID))
                .thenReturn(Optional.empty());
        when(upstream.findEvaluationBySubmission(SUBMISSION_ID)).thenReturn(Optional.empty());

        StudentResultDetailView pending = service.detail(student, SUBMISSION_ID);
        assertThat(pending.status()).isEqualTo("pending_teacher");
        assertThat(pending.aiTotal()).isEqualByComparingTo("90.0");
        assertThat(pending.teacherTotal()).isNull();
        assertThat(pending.finalTotal()).isNull();
        assertThat(pending.finalDimensions()).isEmpty();
        assertThat(pending.teacherComment()).isNull();
        assertThat(pending.aiReportUrl()).isNull();

        StudentResultDetailView failed = service.detail(student, SUBMISSION_ID);
        assertThat(failed.status()).isEqualTo("ai_failed");
        assertThat(failed.aiTotal()).isNull();
        assertThat(failed.errorCode()).isEqualTo("EVALUATION_FAILED");
        assertThat(failed.errorMessage()).isEqualTo("模型失败");
    }

    private CurrentUser user(UUID accountId, AccountType type) {
        return new CurrentUser(new AccountId(accountId), new SchoolId(SCHOOL_ID), type);
    }

    private UpstreamQueryPort.Submission submission(UUID submissionId, UUID taskId,
            Instant submittedAt) {
        return new UpstreamQueryPort.Submission(submissionId, taskId, STUDENT_ID, SESSION_ID,
                UUID.randomUUID(), submittedAt, "submitted");
    }

    private UpstreamQueryPort.Task task(UUID taskId, UUID courseId, String topic) {
        return new UpstreamQueryPort.Task(taskId, courseId, "free", topic, "published", Map.of());
    }

    private UpstreamQueryPort.Course course(UUID courseId, String name) {
        return new UpstreamQueryPort.Course(courseId, SCHOOL_ID, name, "active",
                NOW.plusSeconds(3600), null);
    }

    private FinalScore completedFinal(UUID submissionId, UUID taskId, String total) {
        return new FinalScore(submissionId, taskId, COURSE_ID, STUDENT_ID,
                EVALUATION_ID, null, new BigDecimal(total), null, new BigDecimal(total),
                Map.of("content", new BigDecimal(total)), FinalScoreStatus.COMPLETED,
                UUID.randomUUID(), 1, null, null, NOW);
    }

    private TeacherScore teacherScore() {
        return new TeacherScore(UUID.randomUUID(), SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID,
                UUID.randomUUID(), com.shijiangtai.m7teacher.domain.ScoringMode.TOTAL, Map.of(),
                new BigDecimal("80.0"), "不错", 1, UUID.randomUUID(), NOW, NOW);
    }

    private UpstreamQueryPort.Evaluation evaluation() {
        return new UpstreamQueryPort.Evaluation(EVALUATION_ID, SUBMISSION_ID, SESSION_ID,
                "completed", new BigDecimal("90.0"), NOW, Map.of(), null, null);
    }
}
