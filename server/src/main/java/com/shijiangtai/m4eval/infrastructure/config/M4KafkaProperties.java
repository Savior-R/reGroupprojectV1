package com.shijiangtai.m4eval.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * M4 evaluation queue Kafka configuration (06 §5.1).
 *
 * <p>The queue carries IDs only; the worker pulls manifest and paged input over the internal
 * HTTP API. Topic names and payload field names are part of the Java ↔ Python contract.
 */
@ConfigurationProperties(prefix = "m4.eval.kafka")
public record M4KafkaProperties(
        String bootstrapServers,
        String jobsTopic,
        String deadTopic) {

    public static final String DEFAULT_BOOTSTRAP_SERVERS = "localhost:9092";
    public static final String DEFAULT_JOBS_TOPIC = "evaluation.jobs";
    public static final String DEFAULT_DEAD_TOPIC = "evaluation.dead";

    public M4KafkaProperties {
        bootstrapServers = bootstrapServers == null || bootstrapServers.isBlank()
                ? DEFAULT_BOOTSTRAP_SERVERS : bootstrapServers.trim();
        jobsTopic = jobsTopic == null || jobsTopic.isBlank()
                ? DEFAULT_JOBS_TOPIC : jobsTopic.trim();
        deadTopic = deadTopic == null || deadTopic.isBlank()
                ? DEFAULT_DEAD_TOPIC : deadTopic.trim();
    }
}
