package com.shijiangtai.m4eval.infrastructure.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.shijiangtai.m4eval.application.port.EvaluationQueue.EvaluationDispatchMessage;
import com.shijiangtai.m4eval.infrastructure.config.M4KafkaProperties;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Kafka producer contract (06 §5.1, 02 §7, M4-T03).
 *
 * <p>JSON field names and the integer {@code attempt} are part of the Java ↔ Python contract.
 * Key is {@code evaluation_id} so retries of the same evaluation stay on one partition.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class KafkaEvaluationQueueTest {

    private static final UUID JOB_ID =
            UUID.fromString("22222222-bbbb-bbbb-bbbb-222222222222");
    private static final UUID EVALUATION_ID =
            UUID.fromString("11111111-aaaa-aaaa-aaaa-111111111111");
    private static final UUID SOURCE_ID =
            UUID.fromString("33333333-cccc-cccc-cccc-333333333333");
    private static final UUID SESSION_ID =
            UUID.fromString("44444444-dddd-dddd-dddd-444444444444");
    private static final Instant PUBLISHED_AT = Instant.parse("2026-11-23T08:00:00Z");

    private final ObjectMapper json = JsonMapper.builder().build();
    private final M4KafkaProperties properties = new M4KafkaProperties(
            "kafka:9092", "evaluation.jobs", "evaluation.dead");
    private Producer<String, String> producer;
    private KafkaEvaluationQueue queue;

    @BeforeEach
    void setUp() {
        producer = mock(Producer.class);
        queue = new KafkaEvaluationQueue(properties, json, producer);
    }

    @Test
    void publishWritesTheDocumentedJsonToTheJobsTopic() {
        queue.publish(message(2));

        ArgumentCaptor<ProducerRecord> record = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(producer).send(record.capture(), any());

        assertThat(record.getValue().topic()).isEqualTo("evaluation.jobs");
        assertThat(record.getValue().key()).isEqualTo(EVALUATION_ID.toString());
        Map<String, Object> fields = json.readValue(
                record.getValue().value().toString(), Map.class);
        assertThat(fields)
                .containsEntry("job_id", JOB_ID.toString())
                .containsEntry("evaluation_id", EVALUATION_ID.toString())
                .containsEntry("source_type", "task_submission")
                .containsEntry("source_id", SOURCE_ID.toString())
                .containsEntry("session_id", SESSION_ID.toString())
                .containsEntry("attempt", 2)
                .containsEntry("published_at", "2026-11-23T08:00:00Z");
    }

    @Test
    void deadLetterKeepsTheJobFieldsAndAddsTheReason() {
        queue.deadLetter(message(3), "attempts exhausted");

        ArgumentCaptor<ProducerRecord> record = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(producer).send(record.capture(), any());

        assertThat(record.getValue().topic()).isEqualTo("evaluation.dead");
        assertThat(record.getValue().key()).isEqualTo(EVALUATION_ID.toString());
        Map<String, Object> fields = json.readValue(
                record.getValue().value().toString(), Map.class);
        assertThat(fields)
                .containsEntry("job_id", JOB_ID.toString())
                .containsEntry("attempt", 3)
                .containsEntry("reason", "attempts exhausted");
    }

    @Test
    void deadLetterStoresAnEmptyReasonInsteadOfNull() {
        queue.deadLetter(message(1), null);

        ArgumentCaptor<ProducerRecord> record = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(producer).send(record.capture(), any());

        Map<String, Object> fields = json.readValue(
                record.getValue().value().toString(), Map.class);
        assertThat(fields).containsEntry("reason", "");
    }

    @Test
    void producerConfigUsesDurableIdempotentSettingsAndBoundedBlock() {
        var config = KafkaEvaluationQueue.producerConfig(properties);

        assertThat(config.get("bootstrap.servers")).isEqualTo("kafka:9092");
        assertThat(config.get("acks")).isEqualTo("all");
        assertThat(config.get("enable.idempotence")).isEqualTo("true");
        assertThat(config.get("max.block.ms")).isEqualTo("5000");
        assertThat(config.get("key.serializer"))
                .isEqualTo("org.apache.kafka.common.serialization.StringSerializer");
    }

    @Test
    void defaultTopicsMatchTheContract() {
        M4KafkaProperties defaults = new M4KafkaProperties("", null, null);
        assertThat(defaults.bootstrapServers()).isEqualTo("localhost:9092");
        assertThat(defaults.jobsTopic()).isEqualTo("evaluation.jobs");
        assertThat(defaults.deadTopic()).isEqualTo("evaluation.dead");
    }

    private static EvaluationDispatchMessage message(int attempt) {
        return new EvaluationDispatchMessage(
                JOB_ID, EVALUATION_ID, "task_submission", SOURCE_ID, SESSION_ID,
                attempt, PUBLISHED_AT);
    }
}
