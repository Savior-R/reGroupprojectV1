package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.domain.SearchDocument;
import java.util.List;
import java.util.UUID;

/**
 * One keyset page for a full rebuild.
 *
 * <p>{@code scannedIds} keeps the pagination cursor even when a source row no
 * longer produces a document (for example a deleted training record). The
 * indexer must advance to the last scanned id, not the last document id.
 */
public record SearchDocumentBatch(
        List<UUID> scannedIds,
        List<SearchDocument> documents) {

    public SearchDocumentBatch {
        scannedIds = scannedIds == null ? List.of() : List.copyOf(scannedIds);
        documents = documents == null ? List.of() : List.copyOf(documents);
    }
}
