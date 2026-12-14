package com.shijiangtai.shared.observability;

import java.time.Instant;
import java.util.List;

public interface LokiQueryPort {

    List<LokiEntry> queryRange(String logql, Instant from, Instant to, int limit, boolean backward);

    record LokiEntry(Instant timestamp, String service, String stream, String line) {
    }
}
