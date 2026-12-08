package com.shijiangtai.m10search.application.view;

import java.util.List;

/**
 * `/api/v1/search` response body; field names serialize as snake_case.
 *
 * <p>`page` / `has_more` / `next_cursor` describe the pagination state. For
 * pages within the Elasticsearch result window the client can keep using page
 * numbers; deeper pages send `next_cursor` back and switch to `search_after`.
 */
public record SearchResponse(
        String query,
        List<SearchGroupView> groups,
        long total,
        long tookMs,
        int page,
        boolean hasMore,
        String nextCursor) {

    public SearchResponse {
        groups = groups == null ? List.of() : List.copyOf(groups);
    }

    public SearchResponse(String query, List<SearchGroupView> groups, long total, long tookMs) {
        this(query, groups, total, tookMs, 1, false, null);
    }

    public static SearchResponse empty(String query) {
        return new SearchResponse(query, List.of(), 0, 0);
    }

    public static SearchResponse empty(String query, int page) {
        return new SearchResponse(query, List.of(), 0, 0, page, false, null);
    }
}
