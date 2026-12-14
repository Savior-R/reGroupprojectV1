package com.shijiangtai.m10search.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Embedded Debezium Engine settings for M10.
 *
 * <p>This mode reads PostgreSQL logical replication directly from the app (or a
 * dedicated indexer container) and writes Elasticsearch through the existing
 * alias, so neither a Kafka broker nor Kafka Connect is required. The original
 * Connect-based CDC pipeline remains available through the {@code search}
 * Compose profile.
 */
@ConfigurationProperties(prefix = "m10.search.embedded")
public record SearchEmbeddedProperties(
        boolean enabled,
        String databaseHost,
        int databasePort,
        String databaseName,
        String databaseUser,
        String databasePassword,
        String slotName,
        String publicationName,
        String topicPrefix,
        String snapshotMode,
        String dataDir,
        boolean reindexOnStart,
        String tableIncludeList,
        String columnExcludeList) {

    private static final String DEFAULT_TABLES = String.join(",",
            "m2_course.courses",
            "m2_course.course_teachers",
            "m2_course.course_majors",
            "m3_classroom.tasks",
            "m3_classroom.task_assignments",
            "m4_eval.evaluations",
            "m4_eval.issues",
            "m5_question.questions",
            "m5_question.categories",
            "m6_training.training_templates",
            "m6_training.training_records");

    private static final String DEFAULT_EXCLUDED_COLUMNS = String.join(",",
            "m3_classroom.tasks.reference_material",
            "m3_classroom.tasks.scenario_config",
            "m3_classroom.tasks.rubric_weights",
            "m3_classroom.tasks.question_config",
            "m3_classroom.tasks.config_snapshot",
            "m5_question.questions.answer_points",
            "m6_training.training_templates.config_snapshot",
            "m4_eval.evaluations.weights",
            "m4_eval.evaluations.warnings",
            "m4_eval.evaluations.partial_reasons",
            "m4_eval.evaluations.error_message",
            "m4_eval.evaluations.token_usage",
            "m4_eval.issues.evidence",
            "m4_eval.issues.suggestion");

    public SearchEmbeddedProperties {
        databaseHost = blank(databaseHost) ? "localhost" : databaseHost.trim();
        databasePort = databasePort <= 0 ? 5432 : databasePort;
        databaseName = blank(databaseName) ? "shijiangtai" : databaseName.trim();
        databaseUser = blank(databaseUser) ? "shijiangtai" : databaseUser.trim();
        databasePassword = databasePassword == null ? "" : databasePassword;
        slotName = blank(slotName) ? "shijiangtai_search_embedded" : slotName.trim();
        publicationName = blank(publicationName)
                ? "shijiangtai_search_embedded_pub" : publicationName.trim();
        topicPrefix = blank(topicPrefix) ? "shijiangtai" : topicPrefix.trim();
        snapshotMode = blank(snapshotMode) ? "initial" : snapshotMode.trim();
        dataDir = blank(dataDir) ? "/tmp/m10-search-embedded" : dataDir.trim();
        tableIncludeList = blank(tableIncludeList) ? DEFAULT_TABLES : tableIncludeList.trim();
        columnExcludeList = blank(columnExcludeList)
                ? DEFAULT_EXCLUDED_COLUMNS : columnExcludeList.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
