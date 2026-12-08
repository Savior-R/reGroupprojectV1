package com.shijiangtai.m10search.domain;

import java.util.List;
import java.util.Objects;

/**
 * Elasticsearch filter clause built from the current account, never from client input.
 *
 * <p>{@link Term} matches one exact value; array fields match when any element
 * equals the value. {@link AnyOf} expresses the "assigned to me or taught by me"
 * union used by multi-role accounts.
 */
public sealed interface SearchFilter permits SearchFilter.Term, SearchFilter.AnyOf {

    record Term(String field, Object value) implements SearchFilter {
        public Term {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(value, "value");
        }
    }

    record AnyOf(List<SearchFilter> filters) implements SearchFilter {
        public AnyOf {
            filters = List.copyOf(filters);
            if (filters.isEmpty()) {
                throw new IllegalArgumentException("AnyOf requires at least one filter");
            }
        }
    }

    static Term term(String field, Object value) {
        return new Term(field, value);
    }

    static AnyOf anyOf(SearchFilter... filters) {
        return new AnyOf(List.of(filters));
    }
}
