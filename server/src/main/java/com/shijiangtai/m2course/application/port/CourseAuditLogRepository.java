package com.shijiangtai.m2course.application.port;

import com.shijiangtai.m2course.application.view.CourseAuditLogView;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import java.time.Instant;
import java.util.List;

/** Course metadata audit trail (admin course detail). */
public interface CourseAuditLogRepository {

    void record(
            CourseId courseId,
            AccountId actorId,
            String action,
            String summary,
            Instant now);

    List<CourseAuditLogView> findRecent(CourseId courseId, int limit);
}
