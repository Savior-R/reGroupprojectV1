package com.shijiangtai.m3classroom.application.command;

import com.shijiangtai.m3classroom.domain.task.QuestionConfig;
import com.shijiangtai.m3classroom.domain.task.ScenarioConfig;
import com.shijiangtai.m3classroom.domain.task.TaskMode;
import com.shijiangtai.shared.domain.CourseId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CreateTaskCommand(
        CourseId courseId,
        TaskMode mode,
        String topic,
        String textbookVersion,
        Integer durationRecommendedSeconds,
        Integer durationMaxSeconds,
        Map<String, Integer> rubricWeights,
        ScenarioConfig scenario,
        List<VirtualStudentSpec> virtualStudents,
        QuestionConfig questionConfig,
        UUID sourceTrainingTemplateId) {

    /** Kept for tests / callers written before the M6 prefill field existed. */
    public CreateTaskCommand(
            CourseId courseId,
            TaskMode mode,
            String topic,
            String textbookVersion,
            Integer durationRecommendedSeconds,
            Integer durationMaxSeconds,
            Map<String, Integer> rubricWeights,
            ScenarioConfig scenario,
            List<VirtualStudentSpec> virtualStudents,
            QuestionConfig questionConfig) {
        this(courseId, mode, topic, textbookVersion, durationRecommendedSeconds,
                durationMaxSeconds, rubricWeights, scenario, virtualStudents, questionConfig,
                null);
    }
}
