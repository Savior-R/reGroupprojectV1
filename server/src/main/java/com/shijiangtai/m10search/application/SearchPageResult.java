package com.shijiangtai.m10search.application;

import java.util.List;

/** Result of one index query: filtered total, current page hits and ES took time. */
public record SearchPageResult(long total, List<SearchHit> hits, long tookMs) {

    public SearchPageResult {
        hits = hits == null ? List.of() : List.copyOf(hits);
    }

    public static SearchPageResult empty() {
        return new SearchPageResult(0, List.of(), 0);
    }
}
