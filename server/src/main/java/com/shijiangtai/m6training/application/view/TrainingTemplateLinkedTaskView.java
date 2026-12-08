package com.shijiangtai.m6training.application.view;

import java.time.Instant;
import java.util.UUID;

/** A task created from this teacher template (05C §3.4 source traceability). */
public record TrainingTemplateLinkedTaskView(
        UUID taskId,
        UUID courseId,
        String courseName,
        String topic,
        String status,
        Instant publishedAt,
        Instant createdAt) {
}
