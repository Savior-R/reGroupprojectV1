package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchType;
import java.util.List;
import java.util.UUID;

/**
 * Search read port. Implemented by the Elasticsearch HTTP adapter; unit tests
 * provide an in-memory fake so permission behaviour can be verified without ES.
 */
public interface SearchIndexPort {

    SearchPageResult search(
            SearchType type, String query, List<SearchFilter> filters, int from, int size);

    /**
     * Deep-pagination query. Implementations that do not support
     * `search_after` fall back to the ordinary page query.
     */
    default SearchPageResult search(
            SearchType type,
            String query,
            List<SearchFilter> filters,
            int from,
            int size,
            List<Object> searchAfter) {
        return search(type, query, filters, from, size);
    }

    /** Ensure the alias and its backing index exist for every object type. */
    void ensureIndices();

    /** Idempotent upsert through the stable alias. */
    void upsert(SearchType type, SearchDocument document);

    /** Batch upsert through the stable alias; used by CDC and tests. */
    default void upsertBatch(SearchType type, List<SearchDocument> documents) {
        for (SearchDocument document : documents) {
            upsert(type, document);
        }
    }

    /** Delete by document id; missing documents are ignored. */
    void delete(SearchType type, UUID id);

    /** Create an empty physical index for a full rebuild and return its name. */
    String createRebuildIndex(SearchType type);

    /** Write a document into a physical rebuild index, not through the alias. */
    void upsertInto(SearchType type, String physicalIndex, SearchDocument document);

    /** Bulk-write into a physical rebuild index; avoids one HTTP call per row. */
    default void upsertBatchInto(
            SearchType type, String physicalIndex, List<SearchDocument> documents) {
        for (SearchDocument document : documents) {
            upsertInto(type, physicalIndex, document);
        }
    }

    /** Atomically point the alias at the rebuilt physical index. */
    void switchAlias(SearchType type, String physicalIndex);

    /** Force a refresh so newly indexed documents become visible immediately. */
    void refresh(SearchType type);

    /**
     * Delete detached physical indexes that still match the type's alias prefix.
     * Used by the periodic lightweight rebuild to bound disk usage; the index
     * currently attached to the alias is always kept. Implementations without
     * versioned physical indexes may keep the no-op default.
     */
    default void deleteStalePhysicalIndices(SearchType type) {
    }
}
