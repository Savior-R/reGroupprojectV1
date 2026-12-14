package com.shijiangtai.shared.observability;

import java.time.Instant;
import java.util.List;

public record LogQuery(
        List<String> services,
        List<String> levels,
        String traceId,
        String keyword,
        Instant from,
        Instant to,
        int limit,
        boolean backward) {
}
