package com.shijiangtai.shared.observability;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class LokiClient implements LokiQueryPort {

    private final RestClient client;
    private final ObjectMapper json;

    public LokiClient(
            @Qualifier("lokiRestClient") RestClient client,
            ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    @Override
    public List<LokiEntry> queryRange(
            String logql, Instant from, Instant to, int limit, boolean backward) {
        // LogQL 里含 { } " 等字符，必须作为模板变量展开后再编码；
        // 直接 queryParam 传值会被当作模板占位符而跳过编码。
        URI uri = UriComponentsBuilder.fromPath("/loki/api/v1/query_range")
                .queryParam("query", "{query}")
                .queryParam("start", "{start}")
                .queryParam("end", "{end}")
                .queryParam("limit", "{limit}")
                .queryParam("direction", "{direction}")
                .buildAndExpand(
                        logql,
                        toNanos(from),
                        toNanos(to),
                        limit,
                        backward ? "backward" : "forward")
                .encode()
                .toUri();

        String body;
        try {
            body = client.get().uri(uri).retrieve().body(String.class);
        } catch (RestClientException exception) {
            throw new DomainException(ErrorCode.LOG_STORE_UNAVAILABLE, "日志服务暂不可用");
        }
        if (body == null || body.isBlank()) {
            throw new DomainException(ErrorCode.LOG_STORE_BAD_RESPONSE, "日志服务返回空响应");
        }
        try {
            return parse(body);
        } catch (RuntimeException exception) {
            throw new DomainException(ErrorCode.LOG_STORE_BAD_RESPONSE, "日志服务返回异常");
        }
    }

    private List<LokiEntry> parse(String body) {
        JsonNode root = json.readTree(body);
        JsonNode results = root.path("data").path("result");
        if (!results.isArray()) {
            throw new IllegalStateException("Loki result is not an array");
        }
        List<LokiEntry> entries = new ArrayList<>();
        for (JsonNode streamNode : results) {
            String service = text(streamNode.path("stream").path("service"));
            if (service.isBlank()) {
                service = "unknown";
            }
            String stream = text(streamNode.path("stream").path("stream"));
            if (stream.isBlank()) {
                stream = "stdout";
            }
            for (JsonNode value : streamNode.path("values")) {
                long nanos = Long.parseLong(text(value.get(0)));
                entries.add(new LokiEntry(
                        Instant.ofEpochSecond(0, nanos), service, stream, text(value.get(1))));
            }
        }
        return entries;
    }

    private static String text(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? "" : node.asString();
    }

    private static long toNanos(Instant instant) {
        return Math.addExact(
                Math.multiplyExact(instant.getEpochSecond(), 1_000_000_000L),
                instant.getNano());
    }
}
