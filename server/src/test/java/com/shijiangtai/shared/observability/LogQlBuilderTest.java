package com.shijiangtai.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class LogQlBuilderTest {

    private static LogQuery query(List<String> levels, String traceId, String keyword) {
        return new LogQuery(
                List.of("app", "ai"),
                levels,
                traceId,
                keyword,
                Instant.parse("2026-12-14T09:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"),
                200,
                true);
    }

    @Test
    void buildsServiceSelectorAndTraceFilter() {
        String logql = LogQlBuilder.build(query(List.of(), "abc-123", null));

        assertThat(logql).startsWith("{service=~\"^(app|ai)$\"}");
        assertThat(logql).contains("|~ \"(trace_id|request_id)=abc-123\"");
    }

    @Test
    void escapesKeywordQuotesAndBackslashes() {
        String logql = LogQlBuilder.build(query(List.of(), null, "a\"b\\c"));

        assertThat(logql).contains("|= \"a\\\"b\\\\c\"");
    }

    @Test
    void addsLevelRegexOnlyWhenLevelsPresent() {
        assertThat(LogQlBuilder.build(query(List.of(), null, null)))
                .doesNotContain("DEBUG|INFO");

        assertThat(LogQlBuilder.build(query(List.of("WARN", "ERROR"), null, null)))
                .contains("|~ \"(?:^|\\\\s)(WARN|WARNING|ERROR|CRITICAL|FATAL|PANIC)(?:\\\\s|:)\"");
    }
}
