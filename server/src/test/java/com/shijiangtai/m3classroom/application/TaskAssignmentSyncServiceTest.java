package com.shijiangtai.m3classroom.application;

import static com.shijiangtai.m3classroom.TestFixtures.CLASS_ID;
import static com.shijiangtai.m3classroom.TestFixtures.COURSE;
import static com.shijiangtai.m3classroom.TestFixtures.COURSE_ID;
import static com.shijiangtai.m3classroom.TestFixtures.NOW;
import static com.shijiangtai.m3classroom.TestFixtures.SCHOOL_ID;
import static com.shijiangtai.m3classroom.TestFixtures.STUDENT;
import static com.shijiangtai.m3classroom.TestFixtures.TEACHER;
import static org.assertj.core.api.Assertions.assertThat;

import com.shijiangtai.m3classroom.domain.task.CourseInfo;
import com.shijiangtai.m3classroom.domain.task.CourseStudentInfo;
import com.shijiangtai.m3classroom.domain.task.Task;
import com.shijiangtai.m3classroom.domain.task.TaskDraft;
import com.shijiangtai.m3classroom.domain.task.TaskMode;
import com.shijiangtai.m3classroom.domain.task.RubricWeights;
import com.shijiangtai.m3classroom.domain.task.VirtualStudentConfig;
import com.shijiangtai.m3classroom.support.FakeCourseQueryPort;
import com.shijiangtai.m3classroom.support.InMemoryTaskAssignmentRepository;
import com.shijiangtai.m3classroom.support.InMemoryTaskRepository;
import com.shijiangtai.shared.domain.ClassId;
import com.shijiangtai.shared.domain.TaskId;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TaskAssignmentSyncServiceTest {

    private InMemoryTaskRepository tasks;
    private InMemoryTaskAssignmentRepository assignments;
    private FakeCourseQueryPort courses;
    private TaskAssignmentSyncService syncService;

    @BeforeEach
    void setUp() {
        tasks = new InMemoryTaskRepository();
        assignments = new InMemoryTaskAssignmentRepository();
        courses = new FakeCourseQueryPort();
        courses.addCourse(course(true));
        syncService = new TaskAssignmentSyncService(
                tasks, assignments, courses, UUID::randomUUID, () -> NOW);
    }

    @Test
    void lateJoiningStudentGetsOnlyPublishedTasksAndIsIdempotent() {
        Task published = task("已发布");
        Task closed = task("已关闭");
        closed.close(NOW);
        Task deleted = task("已删除");
        deleted.softDelete(TEACHER, NOW);
        tasks.save(published);
        tasks.save(closed);
        tasks.save(deleted);

        // Student not active in the course yet.
        assertThat(syncService.syncPublishedTasksToStudents(COURSE, List.of(STUDENT))).isZero();
        assertThat(assignments.findByStudent(STUDENT)).isEmpty();

        courses.addStudent(COURSE, new CourseStudentInfo(STUDENT.value(), CLASS_ID));
        int created = syncService.syncPublishedTasksToStudents(COURSE, List.of(STUDENT));

        assertThat(created).isEqualTo(1);
        assertThat(assignments.findByStudent(STUDENT))
                .singleElement()
                .satisfies(assignment -> {
                    assertThat(assignment.taskId()).isEqualTo(published.id());
                    assertThat(assignment.classIdSnapshot()).isEqualTo(new ClassId(CLASS_ID));
                    assertThat(assignment.status().wireValue()).isEqualTo("assigned");
                });
        assertThat(assignments.find(published.id(), STUDENT)).isPresent();
        assertThat(assignments.find(closed.id(), STUDENT)).isEmpty();
        assertThat(assignments.find(deleted.id(), STUDENT)).isEmpty();

        // Repeated join / sync must not duplicate assignments or bump existing ones.
        assertThat(syncService.syncPublishedTasksToStudents(COURSE, List.of(STUDENT))).isZero();
        assertThat(assignments.findByStudent(STUDENT)).hasSize(1);
    }

    @Test
    void archivedCourseIsNotAssigned() {
        courses.addCourse(course(false));
        tasks.save(task("已发布"));
        courses.addStudent(COURSE, new CourseStudentInfo(STUDENT.value(), CLASS_ID));

        assertThat(syncService.syncPublishedTasksToStudents(COURSE, List.of(STUDENT))).isZero();
        assertThat(assignments.findByStudent(STUDENT)).isEmpty();
    }

    @Test
    void unknownCourseAndEmptyStudentListAreNoops() {
        tasks.save(task("已发布"));
        courses.addStudent(COURSE, new CourseStudentInfo(STUDENT.value(), CLASS_ID));

        assertThat(syncService.syncPublishedTasksToStudents(
                new com.shijiangtai.shared.domain.CourseId(UUID.randomUUID()), List.of(STUDENT)))
                .isZero();
        assertThat(syncService.syncPublishedTasksToStudents(COURSE, List.of())).isZero();
        assertThat(assignments.findByStudent(STUDENT)).isEmpty();
    }

    private Task task(String topic) {
        TaskDraft draft = new TaskDraft(
                TaskMode.FREE, topic, "部编版", 900, 1200,
                RubricWeights.defaults(TaskMode.FREE), null,
                List.of(new VirtualStudentConfig(
                        UUID.randomUUID(), "林小雨", "avatar-01", "性格外向",
                        new BigDecimal("0.60"), new BigDecimal("0.50"), new BigDecimal("0.70"),
                        new BigDecimal("0.50"), new BigDecimal("0.40"), 1, 1)),
                null);
        return Task.create(new TaskId(UUID.randomUUID()), COURSE, TEACHER, draft, NOW);
    }

    private CourseInfo course(boolean active) {
        return new CourseInfo(COURSE_ID, SCHOOL_ID, "语文教学论", active,
                Instant.parse("2027-06-30T00:00:00Z"), List.of(TEACHER.value()));
    }
}
