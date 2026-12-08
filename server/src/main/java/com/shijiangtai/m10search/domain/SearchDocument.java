package com.shijiangtai.m10search.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Canonical Elasticsearch document (18 §3.1 / §3.2).
 *
 * <p>Only fields explicitly allowed by the M10 requirements are present. Answer
 * points, material text, transcripts, OCR output and full student answers must
 * never be added here.
 */
public record SearchDocument(
        UUID id,
        String type,
        UUID schoolId,
        String title,
        String description,
        String body,
        String status,
        boolean deleted,
        Instant updatedAt,
        UUID courseId,
        String courseName,
        List<UUID> teacherAccountIds,
        List<String> teacherNames,
        List<UUID> assigneeAccountIds,
        UUID studentAccountId,
        UUID ownerAccountId,
        Map<String, Object> meta) {

    public SearchDocument {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(schoolId, "schoolId");
        title = title == null ? "" : title;
        description = description == null ? "" : description;
        body = body == null ? "" : body;
        status = status == null ? "" : status;
        updatedAt = updatedAt == null ? Instant.EPOCH : updatedAt;
        teacherAccountIds = teacherAccountIds == null ? List.of() : List.copyOf(teacherAccountIds);
        teacherNames = teacherNames == null ? List.of() : List.copyOf(teacherNames);
        assigneeAccountIds = assigneeAccountIds == null ? List.of() : List.copyOf(assigneeAccountIds);
        meta = meta == null ? Map.of() : Map.copyOf(meta);
    }
}
