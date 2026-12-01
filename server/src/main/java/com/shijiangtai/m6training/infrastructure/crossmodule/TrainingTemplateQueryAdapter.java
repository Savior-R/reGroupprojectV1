package com.shijiangtai.m6training.infrastructure.crossmodule;

import com.shijiangtai.m3classroom.application.port.TrainingTemplateQueryPort;
import com.shijiangtai.m6training.domain.TrainingConfigSnapshot;
import com.shijiangtai.m6training.domain.TrainingOwnerRole;
import com.shijiangtai.m6training.domain.TrainingReferenceMaterial;
import com.shijiangtai.m6training.domain.TrainingTemplate;
import com.shijiangtai.m6training.domain.TrainingTemplateRepository;
import com.shijiangtai.m6training.domain.TrainingVirtualStudent;
import com.shijiangtai.m6training.domain.port.CourseDirectoryPort;
import com.shijiangtai.m6training.domain.port.TrainingMaterialObjectReader;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.CourseId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * M6 implementation of the M3 consumer-owned prefill port (05C §3.4, 08 §10.8).
 *
 * <p>Only the owner's active teacher template can be used, and only inside the template's
 * school. Invalid templates return empty so M3 can map the result to
 * {@code TASK_TEMPLATE_INVALID}; a material read failure is an explicit 502 because M3 would
 * otherwise create a task without its required reference material.
 */
@Component
public class TrainingTemplateQueryAdapter implements TrainingTemplateQueryPort {

    private final TrainingTemplateRepository templateRepository;
    private final CourseDirectoryPort courseDirectoryPort;
    private final TrainingMaterialObjectReader materialObjectReader;

    public TrainingTemplateQueryAdapter(
            TrainingTemplateRepository templateRepository,
            CourseDirectoryPort courseDirectoryPort,
            TrainingMaterialObjectReader materialObjectReader) {
        this.templateRepository = templateRepository;
        this.courseDirectoryPort = courseDirectoryPort;
        this.materialObjectReader = materialObjectReader;
    }

    @Override
    public Optional<TaskTemplateConfig> findTaskConfig(
            AccountId teacherId, CourseId courseId, UUID templateId) {
        Optional<TrainingTemplate> found = templateRepository
                .findByIdAndOwner(templateId, teacherId.value())
                .filter(TrainingTemplate::isActive)
                .filter(template -> template.ownerRole() == TrainingOwnerRole.TEACHER);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        TrainingTemplate template = found.get();
        CourseDirectoryPort.CourseInfo course = courseDirectoryPort
                .findCourse(courseId.value())
                .orElse(null);
        if (course == null || !course.schoolId().equals(template.schoolId())) {
            return Optional.empty();
        }

        TrainingConfigSnapshot config = template.config();
        TemplateReferenceMaterial material = material(config.referenceMaterial());
        return Optional.of(new TaskTemplateConfig(
                template.id(),
                config.topic(),
                config.textbookVersion(),
                config.duration().recommendedSeconds(),
                config.duration().maxSeconds(),
                config.weights(),
                config.virtualStudents().stream()
                        .map(TrainingTemplateQueryAdapter::toStudent)
                        .toList(),
                material));
    }

    private TemplateReferenceMaterial material(TrainingReferenceMaterial reference) {
        if (reference == null) {
            return null;
        }
        byte[] bytes = materialObjectReader.read(reference.objectKey())
                .orElseThrow(() -> new DomainException(
                        ErrorCode.TASK_TEMPLATE_MATERIAL_COPY_FAILED,
                        "模板参考材料读取失败",
                        Map.of("field", "reference_material")));
        return new TemplateReferenceMaterial(
                reference.filename(),
                reference.mime(),
                reference.size(),
                reference.parsedText(),
                reference.charCount(),
                bytes);
    }

    private static TemplateVirtualStudent toStudent(TrainingVirtualStudent student) {
        return new TemplateVirtualStudent(
                student.name(),
                student.avatar(),
                student.personalityText(),
                student.activity(),
                student.questionRate(),
                student.ability(),
                student.attentionBaseline(),
                student.disciplineProbability(),
                student.seatNo(),
                student.sortOrder());
    }
}
