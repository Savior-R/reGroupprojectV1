package com.shijiangtai.shared.observability;

import java.time.Instant;

public record LogEntryView(
        Instant timestamp,
        String service,
        String stream,
        String level,
        String traceId,
        String message) {
}
