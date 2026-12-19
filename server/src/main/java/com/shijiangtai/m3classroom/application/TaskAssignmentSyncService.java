package com.shijiangtai.m3classroom.application;

import com.shijiangtai.m3classroom.application.port.CourseQueryPort;
import com.shijiangtai.m3classroom.domain.task.AssignmentStatus;
import com.shijiangtai.m3classroom.domain.task.CourseInfo;
import com.shijiangtai.m3classroom.domain.task.CourseStudentInfo;
import com.shijiangtai.m3classroom.domain.task.Task;
import com.shijiangtai.m3classroom.domain.task.TaskAssignment;
import com.shijiangtai.m3classroom.domain.task.TaskAssignmentRepository;
import com.shijiangtai.m3classroom.domain.task.TaskRepository;
import com.shijiangtai.m3classroom.domain.task.TaskStatus;
import com.shijiangtai.shared.application.ClockProvider;
import com.shijiangtai.shared.application.IdGenerator;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.ClassId;
import com.shijiangtai.shared.domain.CourseId;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Assigns a course's currently published tasks to students who join the course later.
 *
 * <p>Publishing a task assigns all active students at that moment. A student joining the course
 * afterwards receives the same published tasks; closed / deleted tasks are not back-assigned.
 */
@Service
public class TaskAssignmentSyncService {

    private static final Logger log = LoggerFactory.getLogger(TaskAssignmentSyncService.class);

    private final TaskRepository taskRepository;
    private final TaskAssignmentRepository assignmentRepository;
    private final CourseQueryPort courseQueryPort;
    private final IdGenerator idGenerator;
    private final ClockProvider clockProvider;

    public TaskAssignmentSyncService(
            TaskRepository taskRepository,
            TaskAssignmentRepository assignmentRepository,
            CourseQueryPort courseQueryPort,
            IdGenerator idGenerator,
            ClockProvider clockProvider) {
        this.taskRepository = Objects.requireNonNull(taskRepository, "taskRepository");
        this.assignmentRepository =
                Objects.requireNonNull(assignmentRepository, "assignmentRepository");
        this.courseQueryPort = Objects.requireNonNull(courseQueryPort, "courseQueryPort");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.clockProvider = Objects.requireNonNull(clockProvider, "clockProvider");
    }

    /**
     * Runs in a fresh transaction because M2 publishes the join event after its own commit.
     *
     * @return number of newly created assignments
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int syncPublishedTasksToStudents(CourseId courseId, List<AccountId> studentIds) {
        Objects.requireNonNull(courseId, "courseId");
        if (studentIds == null || studentIds.isEmpty()) {
            return 0;
        }
        CourseInfo course = courseQueryPort.findCourse(courseId).orElse(null);
        if (course == null || !course.active()) {
            return 0;
        }
        Set<UUID> wanted = studentIds.stream()
                .map(AccountId::value)
                .collect(Collectors.toSet());
        Map<UUID, CourseStudentInfo> activeStudents = new LinkedHashMap<>();
        for (CourseStudentInfo student : courseQueryPort.activeStudents(courseId)) {
            if (wanted.contains(student.accountId())) {
                activeStudents.put(student.accountId(), student);
            }
        }
        if (activeStudents.isEmpty()) {
            return 0;
        }
        List<Task> published = taskRepository.findByCourse(courseId).stream()
                .filter(task -> task.status() == TaskStatus.PUBLISHED)
                .toList();
        if (published.isEmpty()) {
            return 0;
        }
        Instant now = clockProvider.now();
        int created = 0;
        for (Task task : published) {
            for (CourseStudentInfo student : activeStudents.values()) {
                TaskAssignment assignment = new TaskAssignment(
                        idGenerator.nextId(),
                        task.id(),
                        new AccountId(student.accountId()),
                        student.classId() == null ? null : new ClassId(student.classId()),
                        now,
                        AssignmentStatus.ASSIGNED);
                if (assignmentRepository.insertIfAbsent(assignment)) {
                    created++;
                }
            }
        }
        if (created > 0) {
            log.info("task_assignments_synced course={} students={} tasks={} created={}",
                    courseId.value(), activeStudents.size(), published.size(), created);
        }
        return created;
    }
}
