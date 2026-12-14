package com.shijiangtai.m10search.application.index;

import com.shijiangtai.m10search.application.SearchDocumentBatch;
import com.shijiangtai.m10search.application.SearchDocumentRepository;
import com.shijiangtai.m10search.application.SearchIndexPort;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * CDC application + full rebuild (18 §5.2).
 *
 * <p>CDC payloads only carry the source key. The final document is always
 * re-read from PostgreSQL so cross-table fields (course name, teacher group,
 * assignees, report issues) are consistent and field allow-lists live in one
 * place.
 */
@Service
public class SearchIndexerService {

    private static final Logger log = LoggerFactory.getLogger(SearchIndexerService.class);

    private final SearchIndexPort index;
    private final SearchDocumentRepository repository;
    private final SearchProperties properties;

    public SearchIndexerService(
            SearchIndexPort index,
            SearchDocumentRepository repository,
            SearchProperties properties) {
        this.index = index;
        this.repository = repository;
        this.properties = properties;
    }

    public void ensureIndices() {
        index.ensureIndices();
    }

    /** Apply one Debezium row change. */
    public void apply(SourceTable table, UUID id) {
        switch (table) {
            case COURSES, COURSE_TEACHERS, COURSE_MAJORS -> {
                upsertCourse(id);
                rebuildTasks(id);
            }
            case TASKS, TASK_ASSIGNMENTS -> upsertTask(id);
            case EVALUATIONS, ISSUES -> upsertReport(id);
            case QUESTIONS -> upsertQuestion(id);
            case CATEGORIES -> rebuildQuestions(id);
            case TEMPLATES -> upsertTemplate(id);
            case TRAINING_RECORDS -> repository.findEvaluationIdByTrainingRecordId(id)
                    .ifPresent(this::upsertReport);
        }
    }

    public SearchReindexSummary reindexAll() {
        long started = System.nanoTime();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SearchType type : SearchType.values()) {
            SearchReindexSummary summary = reindex(type);
            counts.put(type.code(), summary.indexed().getOrDefault(type.code(), 0));
        }
        long tookMs = (System.nanoTime() - started) / 1_000_000;
        log.info("M10 全量重建完成 indexed={} took_ms={}", counts, tookMs);
        return new SearchReindexSummary(counts, tookMs);
    }

    /** Remove physical indexes detached by previous periodic rebuilds. */
    public void cleanupOldIndices() {
        for (SearchType type : SearchType.values()) {
            try {
                index.deleteStalePhysicalIndices(type);
            } catch (RuntimeException exception) {
                log.warn("M10 清理旧索引失败 type={} error={}",
                        type.code(), exception.getClass().getSimpleName());
            }
        }
    }

    public SearchReindexSummary reindex(SearchType type) {
        long started = System.nanoTime();
        String physical = index.createRebuildIndex(type);
        int count = 0;
        UUID after = null;
        int pageSize = properties.indexer().rebuildPageSize();
        while (true) {
            SearchDocumentBatch batch = repository.findBatch(type, after, pageSize);
            if (batch.scannedIds().isEmpty()) {
                break;
            }
            if (!batch.documents().isEmpty()) {
                index.upsertBatchInto(type, physical, batch.documents());
                count += batch.documents().size();
            }
            after = batch.scannedIds().getLast();
            if (batch.scannedIds().size() < pageSize) {
                break;
            }
        }
        index.switchAlias(type, physical);
        index.refresh(type);
        long tookMs = (System.nanoTime() - started) / 1_000_000;
        log.info("M10 索引重建完成 type={} physical={} docs={} took_ms={}",
                type.code(), physical, count, tookMs);
        return new SearchReindexSummary(Map.of(type.code(), count), tookMs);
    }

    private void upsertCourse(UUID id) {
        upsert(SearchType.COURSE, id);
    }

    private void upsertTask(UUID id) {
        upsert(SearchType.TASK, id);
    }

    private void upsertReport(UUID id) {
        upsert(SearchType.REPORT, id);
    }

    private void upsertQuestion(UUID id) {
        upsert(SearchType.QUESTION, id);
    }

    private void upsertTemplate(UUID id) {
        upsert(SearchType.TEMPLATE, id);
    }

    private void upsert(SearchType type, UUID id) {
        Optional<SearchDocument> document = repository.find(type, id);
        if (document.isPresent()) {
            index.upsert(type, document.get());
        } else {
            index.delete(type, id);
        }
    }

    private void rebuildTasks(UUID courseId) {
        for (UUID taskId : repository.findTaskIdsByCourse(courseId)) {
            upsertTask(taskId);
        }
    }

    private void rebuildQuestions(UUID categoryId) {
        for (UUID questionId : repository.findQuestionIdsByCategory(categoryId)) {
            upsertQuestion(questionId);
        }
    }
}
