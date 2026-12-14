package com.shijiangtai.shared.observability;

import java.time.Instant;
import java.util.List;

public record LogQueryResponse(
        List<LogEntryView> entries,
        boolean hasMore,
        Instant nextTo) {
}
