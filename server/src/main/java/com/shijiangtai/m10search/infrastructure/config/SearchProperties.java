package com.shijiangtai.m10search.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** M10 search / indexer configuration (18 §8). */
@ConfigurationProperties(prefix = "m10.search")
public record SearchProperties(
        String elasticsearchUrl,
        Duration connectTimeout,
        Duration readTimeout,
        Integer maxResultWindow,
        Indexer indexer) {

    public SearchProperties {
        elasticsearchUrl = elasticsearchUrl == null || elasticsearchUrl.isBlank()
                ? "http://localhost:9200" : elasticsearchUrl;
        connectTimeout = connectTimeout == null ? Duration.ofSeconds(2) : connectTimeout;
        readTimeout = readTimeout == null ? Duration.ofSeconds(10) : readTimeout;
        maxResultWindow = maxResultWindow == null || maxResultWindow < 100
                ? 10_000 : maxResultWindow;
    }

    public record Indexer(
            boolean enabled,
            String bootstrapServers,
            String topicPattern,
            String consumerGroup,
            boolean reindexOnStart,
            int rebuildPageSize) {

        public Indexer {
            bootstrapServers = bootstrapServers == null ? "" : bootstrapServers;
            topicPattern = topicPattern == null || topicPattern.isBlank()
                    ? "shijiangtai\\.(m2_course|m3_classroom|m4_eval|m5_question|m6_training)\\..*"
                    : topicPattern;
            consumerGroup = consumerGroup == null || consumerGroup.isBlank()
                    ? "shijiangtai-search-indexer" : consumerGroup;
            rebuildPageSize = rebuildPageSize <= 0 ? 200 : rebuildPageSize;
        }
    }
}
