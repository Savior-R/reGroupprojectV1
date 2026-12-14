package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.domain.M7ErrorCode;
import com.shijiangtai.m7teacher.domain.M7Exception;
import com.shijiangtai.shared.application.AccountType;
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

@ExtendWith(MockitoExtension.class)
class M7AccessPolicyTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID SUBMISSION_ID = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private UpstreamQueryPort upstream;

    @InjectMocks
    private M7AccessPolicy accessPolicy;

    private final CurrentUser teacher = user(TEACHER_ID, AccountType.TEACHER);
    private final CurrentUser student = user(STUDENT_ID, AccountType.STUDENT);
    private final CurrentUser admin = user(UUID.randomUUID(), AccountType.ADMIN);

    @Test
    void requireTeacherTaskRejectsAdminAndStudentBeforeLookup() {
        assertThatThrownBy(() -> accessPolicy.requireTeacherTask(admin, TASK_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);
        assertThatThrownBy(() -> accessPolicy.requireTeacherTask(student, TASK_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);

        verifyNoInteractions(upstream);
    }

    @Test
    void requireTeacherTaskRejectsMissingTaskOrCourse() {
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> accessPolicy.requireTeacherTask(teacher, TASK_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.RESOURCE_NOT_FOUND);

        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task("published")));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> accessPolicy.requireTeacherTask(teacher, TASK_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void requireTeacherTaskRejectsCrossSchoolAndNonMember() {
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task("published")));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course(
                UUID.randomUUID(), "active", null)));
        assertThatThrownBy(() -> accessPolicy.requireTeacherTask(teacher, TASK_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.CROSS_SCHOOL_ACCESS);

        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course(
                SCHOOL_ID, "active", null)));
        when(upstream.isTeacherInGroup(COURSE_ID, TEACHER_ID)).thenReturn(false);
        assertThatThrownBy(() -> accessPolicy.requireTeacherTask(teacher, TASK_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_NOT_IN_GROUP);
    }

    @Test
    void requireTeacherTaskBuildsContextForCourseTeacher() {
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task("published")));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course(
                SCHOOL_ID, "active", null)));
        when(upstream.isTeacherInGroup(COURSE_ID, TEACHER_ID)).thenReturn(true);

        TaskContext context = accessPolicy.requireTeacherTask(teacher, TASK_ID);

        assertThat(context.task().id()).isEqualTo(TASK_ID);
        assertThat(context.course().id()).isEqualTo(COURSE_ID);
        assertThat(context.rubric().dimensions()).hasSize(5);
    }

    @Test
    void requireSubmissionViewerEnforcesRoleAndOwnership() {
        when(upstream.findSubmission(SUBMISSION_ID))
                .thenReturn(Optional.of(submission(STUDENT_ID)));
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task("published")));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course(
                SCHOOL_ID, "active", null)));
        when(upstream.isTeacherInGroup(COURSE_ID, TEACHER_ID)).thenReturn(true);

        SubmissionAccess teacherAccess = accessPolicy.requireSubmissionViewer(
                teacher, SUBMISSION_ID);
        assertThat(teacherAccess.teacherViewer()).isTrue();

        SubmissionAccess studentAccess = accessPolicy.requireSubmissionViewer(
                student, SUBMISSION_ID);
        assertThat(studentAccess.teacherViewer()).isFalse();

        assertThatThrownBy(() -> accessPolicy.requireSubmissionViewer(admin, SUBMISSION_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);
    }

    @Test
    void requireSubmissionViewerRejectsOtherStudentsSubmission() {
        CurrentUser otherStudent = user(UUID.randomUUID(), AccountType.STUDENT);
        when(upstream.findSubmission(SUBMISSION_ID))
                .thenReturn(Optional.of(submission(STUDENT_ID)));
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task("published")));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course(
                SCHOOL_ID, "active", null)));

        assertThatThrownBy(() -> accessPolicy.requireSubmissionViewer(
                otherStudent, SUBMISSION_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);
    }

    @Test
    void requireTeacherSubmissionRejectsStudentViewer() {
        when(upstream.findSubmission(SUBMISSION_ID))
                .thenReturn(Optional.of(submission(STUDENT_ID)));
        when(upstream.findTask(TASK_ID)).thenReturn(Optional.of(task("published")));
        when(upstream.findCourse(COURSE_ID)).thenReturn(Optional.of(course(
                SCHOOL_ID, "active", null)));
        when(upstream.isTeacherInGroup(COURSE_ID, TEACHER_ID)).thenReturn(true);

        SubmissionAccess access = accessPolicy.requireTeacherSubmission(teacher, SUBMISSION_ID);
        assertThat(access.teacherViewer()).isTrue();
        assertThatThrownBy(() -> accessPolicy.requireTeacherSubmission(student, SUBMISSION_ID))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.FORBIDDEN);
    }

    @Test
    void requireNotArchivedAndRequirePublishedRejectReadOnlyStates() {
        TaskContext archived = new TaskContext(course(SCHOOL_ID, "archived", NOW),
                task("published"), com.shijiangtai.m7teacher.domain.Rubric.fromSnapshot(
                        "free", Map.of()));
        TaskContext draft = new TaskContext(course(SCHOOL_ID, "active", null),
                task("draft"), com.shijiangtai.m7teacher.domain.Rubric.fromSnapshot(
                        "free", Map.of()));

        assertThatThrownBy(() -> accessPolicy.requireNotArchived(archived))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.COURSE_ARCHIVED);
        assertThatThrownBy(() -> accessPolicy.requirePublished(draft))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TASK_NOT_DRAFT);
    }

    private CurrentUser user(UUID accountId, AccountType type) {
        return new CurrentUser(new AccountId(accountId), new SchoolId(SCHOOL_ID), type);
    }

    private UpstreamQueryPort.Course course(UUID schoolId, String status, Instant archivedAt) {
        return new UpstreamQueryPort.Course(COURSE_ID, schoolId, "课程", status,
                NOW.plusSeconds(3600), archivedAt);
    }

    private UpstreamQueryPort.Task task(String status) {
        return new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题", status, Map.of());
    }

    private UpstreamQueryPort.Submission submission(UUID studentId) {
        return new UpstreamQueryPort.Submission(SUBMISSION_ID, TASK_ID, studentId,
                UUID.randomUUID(), UUID.randomUUID(), NOW, "submitted");
    }
}
