package com.shijiangtai.m3classroom.application.port;

import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Consumer-owned port for the M6 teacher-template prefill contract (05C §3.4, 08 §10.8).
 *
 * <p>M3 never imports M6 domain classes; M6 provides the adapter and validates owner / role /
 * active / same-school before returning the snapshot. Reference-material bytes are included so
 * M3 can copy the object into task-owned storage before creating the task.
 */
public interface TrainingTemplateQueryPort {

    Optional<TaskTemplateConfig> findTaskConfig(
            AccountId teacherId, CourseId courseId, UUID templateId);

    record TaskTemplateConfig(
            UUID templateId,
            String topic,
            String textbookVersion,
            int durationRecommendedSeconds,
            int durationMaxSeconds,
            Map<String, Integer> weights,
            List<TemplateVirtualStudent> virtualStudents,
            TemplateReferenceMaterial referenceMaterial) {
    }

    record TemplateVirtualStudent(
            String name,
            String avatar,
            String personalityText,
            BigDecimal activity,
            BigDecimal questionRate,
            BigDecimal ability,
            BigDecimal attentionBaseline,
            BigDecimal disciplineProbability,
            int seatNo,
            int sortOrder) {
    }

    record TemplateReferenceMaterial(
            String filename,
            String mime,
            long size,
            String parsedText,
            int charCount,
            byte[] content) {
    }
}
