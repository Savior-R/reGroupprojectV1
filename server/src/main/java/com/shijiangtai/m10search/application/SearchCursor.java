package com.shijiangtai.m10search.application;

import java.util.List;
import java.util.Map;

/**
 * Opaque deep-pagination state (18 §6.1).
 *
 * <p>Elasticsearch `from + size` is only used for the first
 * {@code max-result-window} rows. Deeper pages use `search_after`, so the
 * cursor stores the last sort values for every object type. An empty list means
 * that type has no further rows and can be skipped on the next page.
 *
 * <p>The cursor is encoded as base64url JSON by {@link SearchCursorCodec}; the
 * fingerprint prevents a cursor from one query/account being replayed against
 * another.
 */
public record SearchCursor(
        int version,
        String fingerprint,
        int page,
        Map<String, List<Object>> after,
        Map<String, Long> totals) {

    public static final int CURRENT_VERSION = 1;

    public SearchCursor {
        fingerprint = fingerprint == null ? "" : fingerprint;
        after = after == null ? Map.of() : Map.copyOf(after);
        totals = totals == null ? Map.of() : Map.copyOf(totals);
    }
}
