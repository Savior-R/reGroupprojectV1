package com.shijiangtai.m10search.infrastructure.elasticsearch;

import com.shijiangtai.m10search.application.SearchHit;
import com.shijiangtai.m10search.application.SearchIndexPort;
import com.shijiangtai.m10search.application.SearchPageResult;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Elasticsearch 8 HTTP adapter (18 §3 / §5.2).
 *
 * <p>Uses the stable aliases (`course_v1`, …). Full rebuilds create a new
 * physical index, fill it, then atomically switch the alias. The API and
 * indexer only ever write through the alias (or an explicit rebuild index).
 */
public class ElasticsearchSearchIndex implements SearchIndexPort {

    private static final Logger log = LoggerFactory.getLogger(ElasticsearchSearchIndex.class);
    private static final String MAPPING_RESOURCE = "m10/search-index.json";
    private static final List<String> HIGHLIGHT_FIELDS =
            List.of("title", "description", "body");
    // Explicit UTF-8: these bodies are written by StringHttpMessageConverter,
    // whose legacy default is ISO-8859-1. Without the charset, Chinese titles
    // become question marks before they reach Elasticsearch.
    private static final MediaType JSON_UTF8 =
            new MediaType("application", "json", StandardCharsets.UTF_8);
    private static final MediaType NDJSON_UTF8 =
            new MediaType("application", "x-ndjson", StandardCharsets.UTF_8);
    private static final int BULK_DOCS_PER_REQUEST = 500;

    private final RestClient client;
    private final ObjectMapper json;
    private final String mappingTemplate;
    private final Set<SearchType> ensured = ConcurrentHashMap.newKeySet();

    public ElasticsearchSearchIndex(RestClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
        this.mappingTemplate = readMapping();
    }

    @Override
    public SearchPageResult search(
            SearchType type, String query, List<SearchFilter> filters, int from, int size) {
        return search(type, query, filters, from, size, null);
    }

    @Override
    public SearchPageResult search(
            SearchType type,
            String query,
            List<SearchFilter> filters,
            int from,
            int size,
            List<Object> searchAfter) {
        ensureAlias(type);
        Map<String, Object> body = searchBody(query, filters, from, size, searchAfter);
        String response;
        try {
            response = client.post()
                    .uri("/{index}/_search", type.alias())
                    .contentType(JSON_UTF8)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404
                    && exception.getResponseBodyAsString() != null
                    && exception.getResponseBodyAsString().contains("index_not_found_exception")) {
                return SearchPageResult.empty();
            }
            throw unavailable(exception);
        }
        return parseSearchResponse(type, response);
    }

    @Override
    public void ensureIndices() {
        for (SearchType type : SearchType.values()) {
            ensureAlias(type);
        }
    }

    @Override
    public void upsert(SearchType type, SearchDocument document) {
        ensureAlias(type);
        putDocument(type.alias(), document);
    }

    @Override
    public void upsertBatch(SearchType type, List<SearchDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return;
        }
        ensureAlias(type);
        bulk(type, type.alias(), documents);
    }

    @Override
    public void delete(SearchType type, UUID id) {
        ensureAlias(type);
        try {
            client.delete()
                    .uri("/{index}/_doc/{id}", type.alias(), documentId(type, id))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() != 404) {
                throw unavailable(exception);
            }
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public String createRebuildIndex(SearchType type) {
        String physicalIndex = physicalIndexName(type);
        createIndex(physicalIndex, null);
        return physicalIndex;
    }

    @Override
    public void upsertInto(SearchType type, String physicalIndex, SearchDocument document) {
        putDocument(physicalIndex, document);
    }

    @Override
    public void upsertBatchInto(
            SearchType type, String physicalIndex, List<SearchDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return;
        }
        bulk(type, physicalIndex, documents);
    }

    @Override
    public void switchAlias(SearchType type, String physicalIndex) {
        List<Map<String, Object>> actions = new ArrayList<>();
        for (String oldIndex : currentIndices(type.alias())) {
            if (!oldIndex.equals(physicalIndex)) {
                actions.add(Map.of("remove", Map.of("index", oldIndex, "alias", type.alias())));
            }
        }
        actions.add(Map.of("add", Map.of("index", physicalIndex, "alias", type.alias())));
        try {
            client.post()
                    .uri("/_aliases")
                    .contentType(JSON_UTF8)
                    .body(json.writeValueAsString(Map.of("actions", actions)))
                    .retrieve()
                    .toBodilessEntity();
            ensured.add(type);
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        } catch (RestClientResponseException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void refresh(SearchType type) {
        try {
            client.post()
                    .uri("/{index}/_refresh", type.alias())
                    .retrieve()
                    .toBodilessEntity();
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        } catch (RestClientResponseException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void deleteStalePhysicalIndices(SearchType type) {
        Set<String> current = new HashSet<>(currentIndices(type.alias()));
        if (current.isEmpty()) {
            // Never delete blindly when the alias lookup failed or is temporarily empty.
            return;
        }
        String body;
        try {
            body = client.get()
                    .uri("/{pattern}", type.alias() + "_*")
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return;
            }
            throw unavailable(exception);
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        }
        if (body == null || body.isBlank()) {
            return;
        }
        try {
            Map<String, Object> parsed = json.readValue(
                    body, new TypeReference<Map<String, Object>>() { });
            for (String index : parsed.keySet()) {
                if (current.contains(index)) {
                    continue;
                }
                try {
                    client.delete()
                            .uri("/{index}", index)
                            .retrieve()
                            .toBodilessEntity();
                    log.info("M10 清理旧物理索引 index={} alias={}", index, type.alias());
                } catch (RestClientResponseException exception) {
                    if (exception.getStatusCode().value() != 404) {
                        throw unavailable(exception);
                    }
                }
            }
        } catch (RuntimeException exception) {
            if (exception instanceof DomainException domain) {
                throw domain;
            }
            throw new IllegalStateException("M10 stale index cleanup failed", exception);
        }
    }

    private void ensureAlias(SearchType type) {
        if (ensured.contains(type)) {
            return;
        }
        synchronized (ensured) {
            if (ensured.contains(type)) {
                return;
            }
            try {
                client.head()
                        .uri("/_alias/{alias}", type.alias())
                        .retrieve()
                        .toBodilessEntity();
                ensured.add(type);
            } catch (RestClientResponseException exception) {
                if (exception.getStatusCode().value() != 404) {
                    throw unavailable(exception);
                }
                createIndex(physicalIndexName(type), type.alias());
                ensured.add(type);
            } catch (ResourceAccessException exception) {
                throw unavailable(exception);
            }
        }
    }

    private void createIndex(String physicalIndex, String alias) {
        Map<String, Object> body = mappingBody();
        if (alias != null) {
            body.put("aliases", Map.of(alias, Map.of()));
        }
        try {
            client.put()
                    .uri("/{index}", physicalIndex)
                    .contentType(JSON_UTF8)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .toBodilessEntity();
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        } catch (RestClientResponseException exception) {
            throw unavailable(exception);
        }
    }

    private void putDocument(String index, SearchDocument document) {
        SearchType type = SearchType.fromCode(document.type()).orElse(null);
        if (type == null) {
            throw new IllegalArgumentException("Unknown search document type: " + document.type());
        }
        try {
            client.put()
                    .uri("/{index}/_doc/{id}", index, documentId(type, document.id()))
                    .contentType(JSON_UTF8)
                    .body(json.writeValueAsString(document))
                    .retrieve()
                    .toBodilessEntity();
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        } catch (RestClientResponseException exception) {
            throw unavailable(exception);
        }
    }

    /**
     * NDJSON bulk write. Rebuilding a 10M-course demo one document per HTTP
     * request is not practical, so full rebuilds use this path. Request size is
     * bounded so a single batch stays well below the default HTTP limits.
     */
    private void bulk(SearchType type, String index, List<SearchDocument> documents) {
        for (int start = 0; start < documents.size(); start += BULK_DOCS_PER_REQUEST) {
            int end = Math.min(start + BULK_DOCS_PER_REQUEST, documents.size());
            StringBuilder body = new StringBuilder();
            for (SearchDocument document : documents.subList(start, end)) {
                try {
                    Map<String, Object> action = Map.of(
                            "index", Map.of("_id", documentId(type, document.id())));
                    body.append(json.writeValueAsString(action)).append('\n');
                    body.append(json.writeValueAsString(document)).append('\n');
                } catch (RuntimeException exception) {
                    throw new IllegalStateException("M10 bulk document serialization failed",
                            exception);
                }
            }
            try {
                String response = client.post()
                        .uri("/{index}/_bulk", index)
                        .contentType(NDJSON_UTF8)
                        .body(body.toString())
                        .retrieve()
                        .body(String.class);
                if (response != null && json.readTree(response).path("errors").asBoolean(false)) {
                    log.error("Elasticsearch bulk 写入部分失败 index={} batch_size={}",
                            index, end - start);
                    throw new DomainException(
                            ErrorCode.SEARCH_UNAVAILABLE, "搜索索引写入失败", Map.of());
                }
            } catch (ResourceAccessException exception) {
                throw unavailable(exception);
            } catch (RestClientResponseException exception) {
                throw unavailable(exception);
            }
        }
    }

    private List<String> currentIndices(String alias) {
        try {
            String body = client.get()
                    .uri("/_alias/{alias}", alias)
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) {
                return List.of();
            }
            Map<String, Object> parsed = json.readValue(
                    body, new TypeReference<Map<String, Object>>() { });
            return List.copyOf(parsed.keySet());
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return List.of();
            }
            throw unavailable(exception);
        } catch (ResourceAccessException exception) {
            throw unavailable(exception);
        }
    }

    private SearchPageResult parseSearchResponse(SearchType type, String body) {
        if (body == null || body.isBlank()) {
            return SearchPageResult.empty();
        }
        try {
            JsonNode root = json.readTree(body);
            JsonNode totalNode = root.path("hits").path("total");
            long total = totalNode.isObject()
                    ? totalNode.path("value").asLong()
                    : totalNode.asLong();
            long took = root.path("took").asLong();
            List<SearchHit> hits = new ArrayList<>();
            for (JsonNode hit : root.path("hits").path("hits")) {
                JsonNode source = hit.path("_source");
                if (source.isMissingNode() || source.isNull()) {
                    continue;
                }
                SearchDocument document = json.treeToValue(source, SearchDocument.class);
                if (SearchType.fromCode(document.type()).isEmpty()) {
                    log.warn("搜索索引 {} 包含未知 type={}，已跳过该文档", type.alias(), document.type());
                    continue;
                }
                hits.add(new SearchHit(
                        document,
                        highlight(hit.path("highlight")),
                        sortValues(hit.path("sort"))));
            }
            return new SearchPageResult(total, hits, took);
        } catch (RuntimeException exception) {
            log.error("解析 Elasticsearch 搜索响应失败 index={}", type.alias(), exception);
            throw new DomainException(
                    ErrorCode.SEARCH_UNAVAILABLE, "搜索暂不可用", Map.of());
        }
    }

    private static Map<String, String> highlight(JsonNode highlight) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String field : HIGHLIGHT_FIELDS) {
            JsonNode fragments = highlight.path(field);
            if (fragments.isArray() && fragments.size() > 0) {
                values.put(field, fragments.get(0).asString());
            }
        }
        return values;
    }

    private List<Object> sortValues(JsonNode sort) {
        if (!sort.isArray() || sort.isEmpty()) {
            return List.of();
        }
        List<Object> values = new ArrayList<>(sort.size());
        for (JsonNode value : sort) {
            Object converted = json.treeToValue(value, Object.class);
            if (converted != null) {
                values.add(converted);
            }
        }
        return values;
    }

    private Map<String, Object> searchBody(
            String query,
            List<SearchFilter> filters,
            int from,
            int size,
            List<Object> searchAfter) {
        Map<String, Object> bool = new LinkedHashMap<>();
        bool.put("should", List.of(
                Map.of("multi_match", Map.of(
                        "query", query,
                        "fields", List.of("title^3", "description^2", "body"),
                        "type", "best_fields")),
                Map.of("multi_match", Map.of(
                        "query", query,
                        "fields", List.of("title.pinyin^2"),
                        "type", "best_fields",
                        "fuzziness", "AUTO")),
                Map.of("term", Map.of(
                        "title.keyword", Map.of("value", query, "boost", 4)))));
        bool.put("minimum_should_match", 1);
        if (!filters.isEmpty()) {
            bool.put("filter", filters.stream().map(this::filterClause).toList());
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", Map.of("bool", bool));
        // require_field_match=false keeps highlighting on title/description/body
        // when the hit came from the pinyin sub-field or an exact keyword query.
        body.put("highlight", Map.of(
                "pre_tags", List.of("<em>"),
                "post_tags", List.of("</em>"),
                "require_field_match", false,
                "fields", Map.of(
                        "title", Map.of("number_of_fragments", 0),
                        "description", Map.of("fragment_size", 120, "number_of_fragments", 1),
                        "body", Map.of("fragment_size", 160, "number_of_fragments", 1))));
        // `id` is the deterministic tiebreaker required by search_after. The
        // visible score ordering remains title > description > body via boosts.
        body.put("sort", List.of(
                Map.of("_score", Map.of("order", "desc")),
                Map.of("updated_at", Map.of("order", "desc")),
                Map.of("id", Map.of("order", "asc"))));
        if (searchAfter != null && !searchAfter.isEmpty()) {
            body.put("search_after", searchAfter);
        } else {
            body.put("from", from);
        }
        body.put("size", size);
        body.put("track_total_hits", true);
        return body;
    }

    private Map<String, Object> filterClause(SearchFilter filter) {
        if (filter instanceof SearchFilter.Term term) {
            return Map.of("term", Map.of(term.field(), term.value()));
        }
        SearchFilter.AnyOf anyOf = (SearchFilter.AnyOf) filter;
        return Map.of("bool", Map.of(
                "should", anyOf.filters().stream().map(this::filterClause).toList(),
                "minimum_should_match", 1));
    }

    private Map<String, Object> mappingBody() {
        try {
            return json.readValue(mappingTemplate, new TypeReference<Map<String, Object>>() { });
        } catch (RuntimeException exception) {
            throw new IllegalStateException("M10 index mapping is not valid JSON", exception);
        }
    }

    private static String physicalIndexName(SearchType type) {
        return type.alias() + "_" + System.currentTimeMillis()
                + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String documentId(SearchType type, UUID id) {
        return type.code() + ":" + id;
    }

    private static String readMapping() {
        ClassPathResource resource = new ClassPathResource(MAPPING_RESOURCE);
        try (InputStream input = resource.getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Missing M10 index mapping resource", exception);
        }
    }

    private static DomainException unavailable(Exception exception) {
        log.warn("Elasticsearch 不可用: {}", exception.getClass().getSimpleName());
        return new DomainException(ErrorCode.SEARCH_UNAVAILABLE, "搜索暂不可用", Map.of());
    }
}
