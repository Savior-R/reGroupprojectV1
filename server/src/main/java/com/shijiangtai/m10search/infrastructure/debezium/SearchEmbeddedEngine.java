package com.shijiangtai.m10search.infrastructure.debezium;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.application.index.SourceTable;
import com.shijiangtai.m10search.infrastructure.config.SearchEmbeddedProperties;
import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import io.debezium.engine.ChangeEvent;
import io.debezium.engine.DebeziumEngine;
import io.debezium.engine.format.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M10 轻量实时同步：把 Debezium Engine 嵌入当前 JVM。
 *
 * <p>Debezium 直接读取 PostgreSQL 逻辑复制槽，事件只带主键；最终文档仍由
 * {@link SearchIndexerService} 从 PostgreSQL 重新组装，因此字段白名单和
 * 权限过滤与 CDC 模式完全一致。运行本模式时不要再启动 Kafka Connect /
 * 独立 search-indexer，两者会争用同一个复制槽。
 *
 * <p>offset 与 schema history 使用本地文件存储（不依赖 Kafka）；容器部署时
 * 需要把 {@code m10.search.embedded.data-dir} 挂到持久卷，否则重启会重新
 * snapshot。首次启动的 snapshot 是幂等的，重复写入只会覆盖同一文档。
 */
@Component
@ConditionalOnProperty(prefix = "m10.search.embedded", name = "enabled", havingValue = "true")
public class SearchEmbeddedEngine implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SearchEmbeddedEngine.class);
    private static final int MAX_ATTEMPTS = 3;

    private final SearchIndexerService indexer;
    private final SearchEmbeddedProperties properties;
    private final ObjectMapper json;

    public SearchEmbeddedEngine(
            SearchIndexerService indexer,
            SearchEmbeddedProperties properties,
            SearchProperties searchProperties,
            ObjectMapper json) {
        if (searchProperties.indexer().enabled()) {
            throw new IllegalStateException(
                    "M10 embedded Debezium 与 Kafka indexer 不能同时启用");
        }
        this.indexer = indexer;
        this.properties = properties;
        this.json = json;
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile DebeziumEngine<ChangeEvent<String, String>> engine;
    private volatile ExecutorService executor;

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            Path dataDir = Path.of(properties.dataDir());
            Files.createDirectories(dataDir);
            indexer.ensureIndices();
            if (properties.reindexOnStart()) {
                log.info("M10 内嵌 Debezium 启动前全量重建（reindex-on-start=true）");
                indexer.reindexAll();
            }
            engine = DebeziumEngine.create(Json.class)
                    .using(configuration(dataDir))
                    .notifying(this::handle)
                    .using(this::completed)
                    .build();
            executor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "m10-debezium-embedded");
                thread.setDaemon(true);
                return thread;
            });
            executor.execute(engine);
            log.info("M10 内嵌 Debezium 已启动 slot={} publication={} snapshot={}",
                    properties.slotName(), properties.publicationName(),
                    properties.snapshotMode());
        } catch (IOException | RuntimeException exception) {
            running.set(false);
            log.error("M10 内嵌 Debezium 启动失败", exception);
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        DebeziumEngine<ChangeEvent<String, String>> current = engine;
        if (current != null) {
            try {
                current.close();
            } catch (IOException | RuntimeException exception) {
                log.warn("M10 内嵌 Debezium 关闭异常: {}", exception.getClass().getSimpleName());
            }
        }
        ExecutorService currentExecutor = executor;
        if (currentExecutor != null) {
            currentExecutor.shutdown();
            try {
                if (!currentExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                    currentExecutor.shutdownNow();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                currentExecutor.shutdownNow();
            }
        }
        log.info("M10 内嵌 Debezium 已停止");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        // Start after web/data-source beans are ready; Flyway has already migrated the schema.
        return Integer.MAX_VALUE;
    }

    /**
     * Visible for tests: map one Debezium JSON key to the existing indexer entry point.
     */
    void handleKey(String topic, String keyJson) {
        SourceTable table = SourceTable.fromTopic(topic);
        if (table == null) {
            return;
        }
        if (keyJson == null || keyJson.isBlank()) {
            log.warn("M10 内嵌 Debezium 事件缺少 key topic={}", topic);
            return;
        }
        try {
            JsonNode root = json.readTree(keyJson);
            JsonNode payload = root.isObject() && root.has("payload") && !root.get("payload").isNull()
                    ? root.get("payload") : root;
            JsonNode idNode = payload.get(table.keyField());
            if (idNode == null || idNode.isNull()) {
                log.warn("M10 内嵌 Debezium key 缺少字段 table={} field={}",
                        table.qualifiedName(), table.keyField());
                return;
            }
            UUID id = UUID.fromString(idNode.asString());
            applyWithRetry(table, id);
        } catch (RuntimeException exception) {
            log.error("M10 内嵌 Debezium 解析事件失败 topic={} key={}",
                    topic, keyJson, exception);
        }
    }

    private void handle(ChangeEvent<String, String> event) {
        handleKey(event.destination(), event.key());
    }

    private void applyWithRetry(SourceTable table, UUID id) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                indexer.apply(table, id);
                return;
            } catch (RuntimeException exception) {
                last = exception;
                if (attempt < MAX_ATTEMPTS) {
                    sleep(attempt * 200L);
                }
            }
        }
        // No Kafka DLQ in embedded mode. Log and keep the engine running; a startup
        // reindex (or the search-lite scheduler) can repair missed documents.
        log.error("M10 内嵌 Debezium 处理失败 table={} id={} error={}",
                table.qualifiedName(), id,
                last == null ? "unknown" : last.getClass().getSimpleName());
    }

    private void completed(boolean success, String message, Throwable error) {
        running.set(false);
        if (error == null) {
            log.info("M10 内嵌 Debezium 已结束: {}", message);
        } else {
            log.error("M10 内嵌 Debezium 异常结束: {} ({})", message,
                    error.getClass().getSimpleName(), error);
        }
    }

    private Properties configuration(Path dataDir) {
        Properties config = new Properties();
        config.setProperty("name", "shijiangtai-search-embedded");
        config.setProperty("connector.class",
                "io.debezium.connector.postgresql.PostgresConnector");
        config.setProperty("offset.storage",
                "org.apache.kafka.connect.storage.FileOffsetBackingStore");
        config.setProperty("offset.storage.file.filename",
                dataDir.resolve("offsets.dat").toString());
        config.setProperty("offset.flush.interval.ms", "1000");
        config.setProperty("schema.history.internal",
                "io.debezium.storage.file.history.FileSchemaHistory");
        config.setProperty("schema.history.internal.file.filename",
                dataDir.resolve("schema-history.dat").toString());

        config.setProperty("database.hostname", properties.databaseHost());
        config.setProperty("database.port", Integer.toString(properties.databasePort()));
        config.setProperty("database.dbname", properties.databaseName());
        config.setProperty("database.user", properties.databaseUser());
        config.setProperty("database.password", properties.databasePassword());
        config.setProperty("plugin.name", "pgoutput");
        config.setProperty("slot.name", properties.slotName());
        config.setProperty("publication.name", properties.publicationName());
        config.setProperty("publication.autocreate.mode", "filtered");
        config.setProperty("topic.prefix", properties.topicPrefix());
        config.setProperty("table.include.list", properties.tableIncludeList());
        config.setProperty("column.exclude.list", properties.columnExcludeList());
        config.setProperty("snapshot.mode", properties.snapshotMode());
        config.setProperty("tombstones.on.delete", "false");
        config.setProperty("decimal.handling.mode", "string");
        config.setProperty("time.precision.mode", "connect");
        config.setProperty("heartbeat.interval.ms", "10000");
        config.setProperty("key.converter",
                "org.apache.kafka.connect.json.JsonConverter");
        config.setProperty("key.converter.schemas.enable", "false");
        config.setProperty("value.converter",
                "org.apache.kafka.connect.json.JsonConverter");
        config.setProperty("value.converter.schemas.enable", "false");
        return config;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("M10 embedded Debezium interrupted", interrupted);
        }
    }
}
