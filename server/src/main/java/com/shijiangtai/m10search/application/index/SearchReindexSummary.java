package com.shijiangtai.m10search.application.index;

import java.util.Map;

/** Result of a full / per-type rebuild. */
public record SearchReindexSummary(Map<String, Integer> indexed, long tookMs) {

    public SearchReindexSummary {
        indexed = indexed == null ? Map.of() : Map.copyOf(indexed);
    }
}
