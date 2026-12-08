package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only source-of-truth queries used by the indexer and full rebuild.
 *
 * <p>PostgreSQL is authoritative; the indexer assembles documents from these
 * rows and never trusts CDC payload contents as final state.
 */
public interface SearchDocumentRepository {

    Optional<SearchDocument> find(SearchType type, UUID id);

    /** Keyset page of source ids for full rebuilds, ordered by id. */
    List<UUID> findIds(SearchType type, UUID after, int limit);

    /**
     * Keyset page of assembled documents for bulk indexing. The default keeps
     * the single-row behaviour; the JDBC repository overrides the 10M-row
     * course case so a rebuild does not issue one query per course.
     */
    default SearchDocumentBatch findBatch(SearchType type, UUID after, int limit) {
        List<UUID> ids = findIds(type, after, limit);
        List<SearchDocument> documents = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            find(type, id).ifPresent(documents::add);
        }
        return new SearchDocumentBatch(ids, documents);
    }

    List<UUID> findTaskIdsByCourse(UUID courseId);

    List<UUID> findQuestionIdsByCategory(UUID categoryId);

    Optional<UUID> findEvaluationIdByTrainingRecordId(UUID trainingRecordId);
}
