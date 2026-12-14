package com.shijiangtai.m10search.infrastructure.rebuild;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.application.index.SearchReindexSummary;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.m10search.infrastructure.config.SearchRebuildProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Single-machine search sync without Kafka: rebuild the aliases on a schedule.
 *
 * <p>Enabled only with {@code m10.search.rebuild.enabled=true}; the default
 * CDC pipeline ({@code search} Compose profile) is unchanged. A rebuild writes
 * a fresh physical index and atomically switches the alias, so searches keep
 * using the previous index until the new one is ready. Old physical indexes
 * are removed after the switch when cleanup is enabled.
 */
@Component
@ConditionalOnProperty(prefix = "m10.search.rebuild", name = "enabled", havingValue = "true")
public class SearchRebuildScheduler {

    private static final Logger log = LoggerFactory.getLogger(SearchRebuildScheduler.class);

    private final SearchIndexerService indexer;
    private final SearchRebuildProperties properties;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public SearchRebuildScheduler(
            SearchIndexerService indexer,
            SearchRebuildProperties properties) {
        this.indexer = indexer;
        this.properties = properties;
        log.info("M10 轻量同步已启用：每 {} 全量重建，类型={}",
                properties.interval(),
                properties.types().isBlank() ? "全部" : properties.types());
    }

    @Scheduled(
            fixedDelayString = "${m10.search.rebuild.interval:PT30M}",
            initialDelayString = "${m10.search.rebuild.initial-delay:PT60S}")
    public void rebuild() {
        if (!running.compareAndSet(false, true)) {
            log.warn("M10 轻量同步上一轮尚未结束，跳过本轮");
            return;
        }
        long started = System.nanoTime();
        try {
            SearchReindexSummary summary = reindexConfiguredTypes();
            if (properties.cleanup()) {
                indexer.cleanupOldIndices();
            }
            log.info("M10 轻量同步完成 indexed={} took_ms={}",
                    summary.indexed(), (System.nanoTime() - started) / 1_000_000);
        } catch (RuntimeException exception) {
            // Keep serving the previous alias; the next tick retries the rebuild.
            log.error("M10 轻量同步失败，保留当前索引，下一轮重试", exception);
        } finally {
            running.set(false);
        }
    }

    private SearchReindexSummary reindexConfiguredTypes() {
        String raw = properties.types();
        if (raw.isBlank()) {
            return indexer.reindexAll();
        }
        long started = System.nanoTime();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String token : raw.split(",")) {
            String code = token.trim();
            SearchType.fromCode(code).ifPresentOrElse(
                    type -> {
                        SearchReindexSummary summary = indexer.reindex(type);
                        counts.put(type.code(),
                                summary.indexed().getOrDefault(type.code(), 0));
                    },
                    () -> log.warn("M10 轻量同步忽略未知类型: {}", code));
        }
        return new SearchReindexSummary(counts, (System.nanoTime() - started) / 1_000_000);
    }
}
