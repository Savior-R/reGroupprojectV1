package com.shijiangtai.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class LokiClientTest {

    private static final String BODY = """
            {"status":"success","data":{"resultType":"streams","result":[
              {"stream":{"service":"app","stream":"stdout"},
               "values":[["1765696800000000000","2026-12-14 10:00:00.000 INFO [t] [trace_id=abc] hello"]]}
            ]}}
            """;

    @Test
    void parsesLokiStreams() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://loki.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LokiClient client = new LokiClient(builder.build(), JsonMapper.builder().build());

        server.expect(requestTo(org.hamcrest.Matchers.startsWith(
                        "http://loki.test/loki/api/v1/query_range")))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        List<LokiQueryPort.LokiEntry> entries = client.queryRange(
                "{service=~\"app\"}", Instant.parse("2026-12-14T09:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), 200, true);

        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).service()).isEqualTo("app");
        assertThat(entries.get(0).stream()).isEqualTo("stdout");
        assertThat(entries.get(0).line()).contains("trace_id=abc");
        server.verify();
    }

    @Test
    void mapsNon2xxToUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://loki.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LokiClient client = new LokiClient(builder.build(), JsonMapper.builder().build());

        server.expect(requestTo(org.hamcrest.Matchers.startsWith(
                        "http://loki.test/loki/api/v1/query_range")))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client.queryRange(
                "{service=~\"app\"}", Instant.parse("2026-12-14T09:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), 200, true))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.LOG_STORE_UNAVAILABLE);
    }
}
