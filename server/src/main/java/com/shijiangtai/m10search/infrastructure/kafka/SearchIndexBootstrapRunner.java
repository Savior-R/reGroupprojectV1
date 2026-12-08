package com.shijiangtai.m10search.infrastructure.kafka;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.stereotype.Component;

/**
 * Ensures aliases exist, then optionally bootstraps the index from PostgreSQL.
 *
 * <p>This is the fallback for environments where Kafka Connect has not seeded
 * the initial snapshot yet: searching works immediately after startup, and CDC
 * keeps it up to date afterwards. Rebuilds are idempotent.
 */
@Component
@ConditionalOnProperty(prefix = "m10.search.indexer", name = "enabled", havingValue = "true")
public class SearchIndexBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SearchIndexBootstrapRunner.class);

    private final SearchIndexerService indexer;
    private final SearchProperties properties;
    private final ObjectProvider<KafkaListenerEndpointRegistry> listeners;

    public SearchIndexBootstrapRunner(
            SearchIndexerService indexer,
            SearchProperties properties,
            ObjectProvider<KafkaListenerEndpointRegistry> listeners) {
        this.indexer = indexer;
        this.properties = properties;
        this.listeners = listeners;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (properties.indexer().reindexOnStart()) {
            log.info("M10 indexer 启动全量重建（m10.search.indexer.reindex-on-start=true）");
            indexer.reindexAll();
        } else {
            indexer.ensureIndices();
        }
        // Listener autoStartup=false：重建完成后再消费，避免重建窗口内的 CDC
        // 事件写入旧索引而丢失。手动重建接口仍是最终一致（后续事件会修正）。
        listeners.ifAvailable(KafkaListenerEndpointRegistry::start);
    }
}
