package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.domain.SearchDocument;
import java.util.List;
import java.util.Map;

/** One Elasticsearch hit plus its highlighted fragments and sort values. */
public record SearchHit(
        SearchDocument document,
        Map<String, String> highlight,
        List<Object> sortValues) {

    public SearchHit {
        highlight = highlight == null ? Map.of() : Map.copyOf(highlight);
        sortValues = sortValues == null ? List.of() : List.copyOf(sortValues);
    }

    public SearchHit(SearchDocument document, Map<String, String> highlight) {
        this(document, highlight, List.of());
    }
}
