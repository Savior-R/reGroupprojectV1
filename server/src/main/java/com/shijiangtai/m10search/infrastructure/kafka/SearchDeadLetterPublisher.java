package com.shijiangtai.m10search.infrastructure.kafka;

import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Properties;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Best-effort dead-letter publisher for CDC records that still fail after the
 * in-listener retries. The DLQ keeps the original key/value so an operator can
 * replay it after fixing the indexer or Elasticsearch.
 */
@Component
@ConditionalOnProperty(prefix = "m10.search.indexer", name = "enabled", havingValue = "true")
public class SearchDeadLetterPublisher {

    private static final Logger log = LoggerFactory.getLogger(SearchDeadLetterPublisher.class);

    private final KafkaProducer<String, String> producer;

    public SearchDeadLetterPublisher(SearchProperties properties) {
        String bootstrap = properties.indexer().bootstrapServers();
        if (bootstrap == null || bootstrap.isBlank()) {
            this.producer = null;
            log.warn("M10 索引 DLQ 未启用：m10.search.indexer.bootstrap-servers 为空");
            return;
        }
        Properties config = new Properties();
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        this.producer = new KafkaProducer<>(config);
    }

    public void publish(String topic, String key, String value) {
        if (producer == null || value == null) {
            return;
        }
        try {
            producer.send(new ProducerRecord<>(topic, key, value));
        } catch (RuntimeException exception) {
            log.error("M10 索引死信发送失败 topic={}", topic, exception);
        }
    }

    @PreDestroy
    public void close() {
        if (producer != null) {
            producer.close(Duration.ofSeconds(5));
        }
    }
}
