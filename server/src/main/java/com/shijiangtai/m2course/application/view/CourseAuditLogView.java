package com.shijiangtai.m2course.application.view;

import java.time.Instant;
import java.util.UUID;

/** One recent course metadata change shown on the admin detail page. */
public record CourseAuditLogView(
        UUID logId,
        String action,
        String summary,
        UUID actorAccountId,
        String actorUsername,
        Instant createdAt) {
}
