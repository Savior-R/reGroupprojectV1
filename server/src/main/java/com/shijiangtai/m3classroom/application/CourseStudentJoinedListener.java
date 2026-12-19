package com.shijiangtai.m3classroom.application;

import com.shijiangtai.m2course.domain.CourseStudentsJoinedEvent;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Consumes M2's after-commit {@link CourseStudentsJoinedEvent} so late-joining students see
 * tasks that were already published in the course.
 */
@Component
public class CourseStudentJoinedListener {

    private static final Logger log = LoggerFactory.getLogger(CourseStudentJoinedListener.class);

    private final TaskAssignmentSyncService syncService;

    public CourseStudentJoinedListener(TaskAssignmentSyncService syncService) {
        this.syncService = Objects.requireNonNull(syncService, "syncService");
    }

    @EventListener
    public void onStudentsJoined(CourseStudentsJoinedEvent event) {
        if (event == null || event.courseId() == null || event.accountIds().isEmpty()) {
            return;
        }
        try {
            syncService.syncPublishedTasksToStudents(event.courseId(), event.accountIds());
        } catch (RuntimeException exception) {
            // M2's join transaction already committed; keep the join successful and log for retry.
            log.error("failed to assign published tasks for course={} students={}: {}",
                    event.courseId().value(), event.accountIds(), exception.getMessage(), exception);
        }
    }
}
