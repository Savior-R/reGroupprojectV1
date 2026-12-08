package com.shijiangtai.m10search.infrastructure.kafka;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.application.index.SourceTable;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Debezium PostgreSQL change consumer (18 §5).
 *
 * <p>Each record is retried a few times before being forwarded to a per-source
 * DLQ. A poison record never blocks the partition: the listener returns instead
 * of rethrowing, so subsequent documents continue to index.
 */
@Component
@ConditionalOnProperty(prefix = "m10.search.indexer", name = "enabled", havingValue = "true")
public class SearchCdcListener {

    private static final Logger log = LoggerFactory.getLogger(SearchCdcListener.class);
    private static final int MAX_ATTEMPTS = 3;

    private final SearchIndexerService indexer;
    private final SearchDeadLetterPublisher deadLetters;
    private final ObjectMapper json;

    public SearchCdcListener(
            SearchIndexerService indexer,
            SearchDeadLetterPublisher deadLetters,
            ObjectMapper json) {
        this.indexer = indexer;
        this.deadLetters = deadLetters;
        this.json = json;
    }

    @KafkaListener(
            topicPattern = "${m10.search.indexer.topic-pattern:shijiangtai\\.(m2_course|m3_classroom|m4_eval|m5_question|m6_training)\\..*}",
            groupId = "${m10.search.indexer.consumer-group:shijiangtai-search-indexer}",
            autoStartup = "${m10.search.indexer.listener-auto-start:false}")
    public void onMessage(ConsumerRecord<String, String> record) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                handle(record);
                return;
            } catch (RuntimeException exception) {
                last = exception;
                if (attempt < MAX_ATTEMPTS) {
                    sleep(attempt * 200L);
                }
            }
        }
        log.error("M10 CDC 处理失败，转入死信 topic={} offset={} key={} error={}",
                record.topic(), record.offset(), record.key(),
                last == null ? "unknown" : last.getClass().getSimpleName());
        deadLetters.publish(record.topic() + ".dlq", record.key(), record.value());
    }

    private void handle(ConsumerRecord<String, String> record) {
        String value = record.value();
        if (value == null || value.isBlank()) {
            return; // Tombstone; the delete op carries the key in `before`.
        }
        JsonNode root = json.readTree(value);
        JsonNode payload = root.has("payload") ? root.get("payload") : root;
        if (payload == null || payload.isNull()) {
            return;
        }
        SourceTable table = SourceTable.fromTopic(record.topic());
        if (table == null) {
            log.debug("M10 CDC 忽略未订阅的 topic={}", record.topic());
            return;
        }

        String op = text(payload, "op");
        JsonNode data = "d".equals(op) ? payload.get("before") : payload.get("after");
        if (data == null || data.isNull()) {
            return;
        }
        JsonNode idNode = data.get(table.keyField());
        if (idNode == null || idNode.isNull()) {
            log.warn("M10 CDC 事件缺少键字段 table={} field={}",
                    table.qualifiedName(), table.keyField());
            return;
        }
        UUID id = UUID.fromString(idNode.asString());
        indexer.apply(table, id);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asString();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("M10 indexer interrupted", interrupted);
        }
    }

    @PreDestroy
    public void shutdown() {
        log.info("M10 CDC 索引消费停止");
    }
}
