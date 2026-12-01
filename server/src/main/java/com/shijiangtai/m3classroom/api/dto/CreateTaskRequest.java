package com.shijiangtai.m3classroom.api.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record CreateTaskRequest(
        String mode,
        String topic,
        String textbookVersion,
        Integer durationRecommendedSeconds,
        Integer durationMaxSeconds,
        Map<String, Integer> rubricWeights,
        ScenarioRequest scenario,
        List<VirtualStudentRequest> virtualStudents,
        QuestionConfigRequest questionConfig,
        UUID sourceTrainingTemplateId) {

    /** Kept for tests / callers written before the M6 prefill field existed. */
    public CreateTaskRequest(
            String mode,
            String topic,
            String textbookVersion,
            Integer durationRecommendedSeconds,
            Integer durationMaxSeconds,
            Map<String, Integer> rubricWeights,
            ScenarioRequest scenario,
            List<VirtualStudentRequest> virtualStudents,
            QuestionConfigRequest questionConfig) {
        this(mode, topic, textbookVersion, durationRecommendedSeconds, durationMaxSeconds,
                rubricWeights, scenario, virtualStudents, questionConfig, null);
    }
}
