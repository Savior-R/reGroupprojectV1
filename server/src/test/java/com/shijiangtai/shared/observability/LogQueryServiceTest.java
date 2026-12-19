package com.shijiangtai.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shijiangtai.shared.domain.DomainException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class LogQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final LokiQueryPort loki = mock(LokiQueryPort.class);
    private final LogQueryService service = new LogQueryService(
            loki,
            new LogQueryProperties(
                    "http://loki:3100", Duration.ofSeconds(3), Duration.ofDays(7), 1000, null, null),
            CLOCK);

    @Test
    void appliesDefaultsAndMapsEntries() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(5), "app", "stdout",
                        "2026-12-14 09:59:55.000 INFO [t] [trace_id=abc123] http_request")));

        LogQueryResponse response = service.query(null, null, null, null, null, null, null, null);

        assertThat(response.entries()).hasSize(1);
        assertThat(response.entries().get(0).level()).isEqualTo("INFO");
        assertThat(response.entries().get(0).traceId()).isEqualTo("abc123");
        assertThat(response.hasMore()).isFalse();

        ArgumentCaptor<String> logql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(loki).queryRange(
                logql.capture(), any(), any(), anyInt(), anyBoolean());
        assertThat(logql.getValue()).startsWith("{service=~\"^(app|ai|eval-worker|nginx)$\"}");
    }

    @Test
    void allLevelsOmitsLevelFilter() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

        service.query(List.of("app"), List.of("DEBUG", "INFO", "WARN", "ERROR"),
                null, null, null, null, 10, null);

        ArgumentCaptor<String> logql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(loki).queryRange(logql.capture(), any(), any(), anyInt(), anyBoolean());
        assertThat(logql.getValue()).doesNotContain("DEBUG|INFO");
    }

    @Test
    void rejectsUnknownService() {
        assertThatThrownBy(() -> service.query(List.of("evil"), null, null, null, null, null, null, null))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("未知服务");
    }

    @Test
    void rejectsTraceIdWithIllegalCharacters() {
        assertThatThrownBy(() -> service.query(null, null, "abc def", null, null, null, null, null))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("trace_id");
    }

    @Test
    void rejectsRangeLongerThanSevenDays() {
        assertThatThrownBy(() -> service.query(
                null, null, null, null,
                "2026-12-01T00:00:00Z", "2026-12-14T00:00:00Z", null, null))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("7 天");
    }

    @Test
    void clampsLimitToOneThousand() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

        service.query(null, null, null, null, null, null, 99_999, null);

        org.mockito.Mockito.verify(loki).queryRange(
                anyString(), any(), any(), org.mockito.ArgumentMatchers.eq(1000), anyBoolean());
    }

    @Test
    void stripsControlCharactersFromKeyword() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

        service.query(null, null, null, "a\nb", null, null, null, null);

        ArgumentCaptor<String> logql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(loki).queryRange(logql.capture(), any(), any(), anyInt(), anyBoolean());
        assertThat(logql.getValue()).contains("|= \"ab\"");
    }

    @Test
    void sortsNewestFirstAndReturnsOldestAsNextTo() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(NOW.minusSeconds(60), "app", "stdout", "older"),
                new LokiQueryPort.LokiEntry(NOW.minusSeconds(5), "app", "stdout", "newer")));

        LogQueryResponse response = service.query(null, null, null, null, null, null, null, null);

        assertThat(response.entries()).extracting(LogEntryView::message)
                .containsExactly("newer", "older");
        assertThat(response.nextTo()).isEqualTo(NOW.minusSeconds(60));
    }

    @Test
    void extractsAndNormalizesLevelsAcrossJavaPythonAndPostgresFormats() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(6), "ai", "stdout",
                        "INFO:     127.0.0.1:44088 - \"GET /healthz HTTP/1.1\" 200 OK"),
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(5), "ai", "stdout",
                        "2026-12-14 09:59:55,000 WARNING app.request request_id=abc slow"),
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(4), "ai", "stdout",
                        "2026-12-14 09:59:56,000 CRITICAL app.request request_id=abc boom"),
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(3), "postgres", "stdout",
                        "2026-12-14 09:59:57.000 UTC [123] LOG:  checkpoint starting: time"),
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(2), "postgres", "stdout",
                        "2026-12-14 09:59:58.000 UTC [123] FATAL:  database shut down"),
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(1), "app", "stdout",
                        "2026-12-14 09:59:59.000 TRACE [main] [trace_id=abc] c.s.X - detail")));

        LogQueryResponse response = service.query(null, null, null, null, null, null, null, null);

        assertThat(response.entries()).extracting(LogEntryView::level)
                .containsExactlyInAnyOrder("INFO", "WARN", "ERROR", "INFO", "ERROR", "DEBUG");
    }
}
