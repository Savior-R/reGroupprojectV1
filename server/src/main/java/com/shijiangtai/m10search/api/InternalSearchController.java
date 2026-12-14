package com.shijiangtai.m10search.api;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.application.index.SearchReindexSummary;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal rebuild endpoint (18 §11 open question 5, resolved as an internal
 * token-protected endpoint). It is not exposed through Nginx's public routes.
 */
@RestController
@RequestMapping("/internal/search")
public class InternalSearchController {

    private final SearchIndexerService indexer;

    public InternalSearchController(SearchIndexerService indexer) {
        this.indexer = indexer;
    }

    @PostMapping("/reindex")
    public SearchReindexSummary reindex(
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "false") boolean cleanup) {
        SearchReindexSummary summary;
        if (type == null || type.isBlank()) {
            summary = indexer.reindexAll();
        } else {
            SearchType searchType = SearchType.fromCode(type)
                    .orElseThrow(() -> new DomainException(
                            ErrorCode.VALIDATION_ERROR,
                            "type 必须是 course / task / report / question / template"));
            summary = indexer.reindex(searchType);
        }
        if (cleanup) {
            indexer.cleanupOldIndices();
        }
        return summary;
    }
}
