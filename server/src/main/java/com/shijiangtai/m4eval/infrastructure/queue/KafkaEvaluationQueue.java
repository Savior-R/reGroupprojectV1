package com.shijiangtai.m4eval.infrastructure.queue;

import com.shijiangtai.m4eval.application.port.EvaluationQueue;
import com.shijiangtai.m4eval.infrastructure.config.M4KafkaProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Kafka producer for M4 evaluation jobs (06 §5.1, 02 §7).
 *
 * <p>Messages carry IDs only (JSON, snake_case); the worker pulls the manifest and paged input
 * from the internal HTTP API. Key is {@code evaluation_id} so retries of the same evaluation land
 * on the same partition. Send failures are logged; the database row stays {@code queued} and the
 * scheduler re-publishes it after the backoff window.
 */
@Component
public class KafkaEvaluationQueue implements EvaluationQueue {

    private static final Logger log = LoggerFactory.getLogger(KafkaEvaluationQueue.class);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);
    private static final String MAX_BLOCK_MS = "5000";

    private final M4KafkaProperties properties;
    private final ObjectMapper json;
    private final Producer<String, String> injectedProducer;
    private volatile Producer<String, String> producer;

    @Autowired
    public KafkaEvaluationQueue(M4KafkaProperties properties, ObjectMapper json) {
        this(properties, json, null);
    }

    /** Test constructor: inject a mocked producer and avoid connecting to a broker. */
    KafkaEvaluationQueue(
            M4KafkaProperties properties, ObjectMapper json, Producer<String, String> producer) {
        this.properties = properties;
        this.json = json;
        this.injectedProducer = producer;
    }

    @Override
    public void publish(EvaluationDispatchMessage message) {
        String payload = serialize(payloadFields(message));
        send(properties.jobsTopic(), message, payload, false);
    }

    @Override
    public void deadLetter(EvaluationDispatchMessage message, String reason) {
        Map<String, Object> fields = payloadFields(message);
        fields.put("reason", reason == null ? "" : reason);
        String payload = serialize(fields);
        send(properties.deadTopic(), message, payload, true);
        log.warn("evaluation_job_dead_lettered topic={} job={} evaluation={} attempt={} reason={}",
                properties.deadTopic(), message.jobId(), message.evaluationId(),
                message.attempt(), reason);
    }

    private void send(String topic, EvaluationDispatchMessage message, String payload,
            boolean deadLetter) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(topic, message.evaluationId().toString(), payload);
        try {
            Producer<String, String> target = producer();
            target.send(record, (metadata, exception) -> {
                if (exception != null) {
                    log.warn("evaluation_job_{}_failed topic={} job={} evaluation={} attempt={} error={}",
                            deadLetter ? "dead_letter_publish" : "publish",
                            topic, message.jobId(), message.evaluationId(),
                            message.attempt(), exception.getMessage());
                    return;
                }
                if (!deadLetter) {
                    log.debug("evaluation_job_published topic={} job={} evaluation={} attempt={} "
                                    + "partition={} offset={}",
                            topic, message.jobId(), message.evaluationId(), message.attempt(),
                            metadata == null ? null : metadata.partition(),
                            metadata == null ? null : metadata.offset());
                }
            });
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "failed to enqueue evaluation job to Kafka topic " + topic + ": "
                            + exception.getMessage(), exception);
        }
    }

    private Map<String, Object> payloadFields(EvaluationDispatchMessage message) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("job_id", message.jobId().toString());
        fields.put("evaluation_id", message.evaluationId().toString());
        fields.put("source_type", message.sourceType());
        fields.put("source_id", message.sourceId().toString());
        fields.put("session_id", message.sessionId().toString());
        fields.put("attempt", message.attempt());
        fields.put("published_at", message.publishedAt().toString());
        return fields;
    }

    private String serialize(Map<String, Object> fields) {
        try {
            return json.writeValueAsString(fields);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to serialize evaluation job: "
                    + exception.getMessage(), exception);
        }
    }

    private Producer<String, String> producer() {
        Producer<String, String> existing = injectedProducer != null ? injectedProducer : producer;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (producer == null) {
                producer = new KafkaProducer<>(producerConfig(properties));
            }
            return producer;
        }
    }

    static Properties producerConfig(M4KafkaProperties properties) {
        Properties config = new Properties();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, properties.bootstrapServers());
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, MAX_BLOCK_MS);
        config.put(ProducerConfig.CLIENT_ID_CONFIG, "shijiangtai-m4-eval-queue");
        return config;
    }

    @PreDestroy
    public void close() {
        Producer<String, String> current = producer;
        if (current != null) {
            current.close(CLOSE_TIMEOUT);
            producer = null;
        }
    }
}
