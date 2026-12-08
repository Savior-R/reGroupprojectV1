package com.shijiangtai.m10search.infrastructure.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.shijiangtai.m10search.application.SearchPageResult;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/** Verifies the ES wire contract without requiring an Elasticsearch container. */
class ElasticsearchSearchIndexTest {

    private MockRestServiceServer server;
    private ElasticsearchSearchIndex index;

    @BeforeEach
    void setUp() {
        ObjectMapper json = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .build();
        RestClient.Builder builder = RestClient.builder().baseUrl("http://es");
        server = MockRestServiceServer.bindTo(builder).build();
        index = new ElasticsearchSearchIndex(builder.build(), json);
    }

    @Test
    void parsesSnakeCaseSourceAndHighlightWithoutARealCluster() {
        server.expect(requestTo("http://es/_alias/course_v1"))
                .andExpect(method(HttpMethod.HEAD))
                .andRespond(withSuccess());
        server.expect(requestTo("http://es/course_v1/_search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"school_id\"")))
                .andExpect(content().string(containsString("title^3")))
                .andExpect(content().string(containsString("\"require_field_match\":false")))
                .andExpect(content().string(containsString("\"id\":{\"order\":\"asc\"}")))
                .andRespond(withSuccess("""
                        {
                          "took": 7,
                          "hits": {
                            "total": {"value": 1, "relation": "eq"},
                            "hits": [{
                              "_source": {
                                "id": "30000000-0000-0000-0000-000000000001",
                                "type": "course",
                                "school_id": "10000000-0000-0000-0000-000000000001",
                                "title": "数学教学论",
                                "description": "MATH · 课程",
                                "body": "张老师 数学专业",
                                "status": "active",
                                "deleted": false,
                                "teacher_account_ids": ["20000000-0000-0000-0000-000000000010"],
                                "teacher_names": ["张老师"],
                                "assignee_account_ids": [],
                                "meta": {"code": "MATH"}
                              },
                              "highlight": {"title": ["<em>数学</em>教学论"]}
                            }]
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        SearchPageResult result = index.search(
                SearchType.COURSE,
                "数学",
                List.of(SearchFilter.term(
                        "school_id", "10000000-0000-0000-0000-000000000001")),
                0,
                3);

        assertThat(result.total()).isEqualTo(1);
        assertThat(result.tookMs()).isEqualTo(7);
        assertThat(result.hits()).hasSize(1);
        assertThat(result.hits().getFirst().document().title()).isEqualTo("数学教学论");
        assertThat(result.hits().getFirst().document().teacherAccountIds()).hasSize(1);
        assertThat(result.hits().getFirst().document().meta()).containsEntry("code", "MATH");
        assertThat(result.hits().getFirst().highlight())
                .containsEntry("title", "<em>数学</em>教学论");
        server.verify();
    }

    @Test
    void deepSearchUsesSearchAfterAndReturnsSortValues() {
        server.expect(requestTo("http://es/_alias/course_v1"))
                .andExpect(method(HttpMethod.HEAD))
                .andRespond(withSuccess());
        server.expect(requestTo("http://es/course_v1/_search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"search_after\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        containsString("\"from\""))))
                .andRespond(withSuccess("""
                        {
                          "took": 3,
                          "hits": {
                            "total": {"value": 1000000, "relation": "eq"},
                            "hits": [{
                              "_source": {
                                "id": "30000000-0000-0000-0000-000000000001",
                                "type": "course",
                                "school_id": "10000000-0000-0000-0000-000000000001",
                                "title": "深分页演示课程 000000001",
                                "description": "课程",
                                "body": "",
                                "status": "active",
                                "deleted": false,
                                "teacher_account_ids": [],
                                "teacher_names": [],
                                "assignee_account_ids": [],
                                "meta": {}
                              },
                              "sort": [3.5, "2026-12-05T10:00:00Z",
                                       "30000000-0000-0000-0000-000000000001"]
                            }]
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        SearchPageResult result = index.search(
                SearchType.COURSE,
                "深分页",
                List.of(),
                0,
                20,
                List.of(9.0, "2026-12-05T11:00:00Z",
                        "30000000-0000-0000-0000-000000000000"));

        assertThat(result.hits().getFirst().sortValues()).containsExactly(
                3.5, "2026-12-05T10:00:00Z",
                "30000000-0000-0000-0000-000000000001");
        server.verify();
    }

    @Test
    void switchesAliasAtomicallyFromOldPhysicalIndex() {
        server.expect(requestTo("http://es/_alias/course_v1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "{\"course_v1_old\":{\"aliases\":{\"course_v1\":{}}}}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://es/_aliases"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess());

        index.switchAlias(SearchType.COURSE, "course_v1_new");

        server.verify();
    }

    @Test
    void bulkUpsertUsesNdjsonForRebuilds() {
        server.expect(requestTo("http://es/_alias/course_v1"))
                .andExpect(method(HttpMethod.HEAD))
                .andRespond(withSuccess());
        server.expect(requestTo("http://es/course_v1/_bulk"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString(
                        "\"_id\":\"course:30000000-0000-0000-0000-000000000001\"")))
                .andExpect(content().string(containsString("\"title\":\"数学教学论\"")))
                .andRespond(withSuccess("{\"errors\":false}", MediaType.APPLICATION_JSON));

        index.upsertBatch(SearchType.COURSE, List.of(document()));

        server.verify();
    }

    @Test
    void deleteIgnoresMissingDocument() {
        UUID id = UUID.fromString("30000000-0000-0000-0000-000000000001");
        server.expect(requestTo("http://es/_alias/course_v1"))
                .andExpect(method(HttpMethod.HEAD))
                .andRespond(withSuccess());
        server.expect(requestTo("http://es/course_v1/_doc/course%3A" + id))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        index.delete(SearchType.COURSE, id);

        server.verify();
    }

    private static SearchDocument document() {
        return new SearchDocument(
                UUID.fromString("30000000-0000-0000-0000-000000000001"),
                SearchType.COURSE.code(),
                UUID.fromString("10000000-0000-0000-0000-000000000001"),
                "数学教学论",
                "MATH · 课程",
                "",
                "active",
                false,
                Instant.parse("2026-12-05T10:00:00Z"),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                Map.of());
    }
}
