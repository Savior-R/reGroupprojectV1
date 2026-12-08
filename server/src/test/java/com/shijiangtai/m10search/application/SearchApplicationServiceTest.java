package com.shijiangtai.m10search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m10search.application.view.SearchResponse;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.domain.SchoolId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SearchApplicationServiceTest {

    private static final UUID SCHOOL = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID ACCOUNT = UUID.fromString("20000000-0000-0000-0000-000000000020");
    private static final UUID COURSE = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID TASK = UUID.fromString("30000000-0000-0000-0000-000000000002");
    private static final UUID REPORT = UUID.fromString("30000000-0000-0000-0000-000000000003");
    private static final UUID QUESTION = UUID.fromString("30000000-0000-0000-0000-000000000004");
    private static final UUID TEMPLATE = UUID.fromString("30000000-0000-0000-0000-000000000005");
    private static final CurrentUser STUDENT = new CurrentUser(
            new AccountId(ACCOUNT), new SchoolId(SCHOOL), AccountType.STUDENT);

    private FakeIndex index;
    private SearchApplicationService service;

    @BeforeEach
    void setUp() {
        index = new FakeIndex();
        service = new SearchApplicationService(index, new SearchPermissionPolicy());
    }

    @Test
    void studentResultsAreGroupedAndCarryStudentUrls() {
        index.results.put(SearchType.COURSE, page(document(
                SearchType.COURSE, COURSE, "数学教学论", null, Map.of())));
        index.results.put(SearchType.TASK, page(document(
                SearchType.TASK, TASK, "荷塘月色", COURSE, Map.of("course_name", "语文教学论"))));
        index.results.put(SearchType.REPORT, page(document(
                SearchType.REPORT, REPORT, "AI 评测报告", COURSE, Map.of("final_score", 88))));
        index.results.put(SearchType.TEMPLATE, page(document(
                SearchType.TEMPLATE, TEMPLATE, "我的模板", null, Map.of("owner_role", "student"))));
        index.results.put(SearchType.QUESTION, page(document(
                SearchType.QUESTION, QUESTION, "题干", null, Map.of())));

        SearchResponse response = service.search(
                STUDENT, Set.of("student"), "荷塘", "all", 1, 20);

        assertThat(response.total()).isEqualTo(4);
        assertThat(response.groups()).extracting("type")
                .containsExactly("course", "task", "report", "template");
        assertThat(index.calls).doesNotContain(SearchType.QUESTION);
        assertThat(urlOf(response, "course")).isEqualTo("/courses/" + COURSE);
        assertThat(urlOf(response, "task")).isEqualTo("/student/tasks/" + TASK);
        assertThat(urlOf(response, "report")).isEqualTo("/evaluations/" + REPORT + "/report");
        assertThat(urlOf(response, "template"))
                .isEqualTo("/student/training/my-templates/" + TEMPLATE + "/edit");
    }

    @Test
    void teacherResultsExcludeReportsAndUseTeacherUrls() {
        index.results.put(SearchType.COURSE, page(document(
                SearchType.COURSE, COURSE, "数学教学论", null, Map.of())));
        index.results.put(SearchType.TASK, page(document(
                SearchType.TASK, TASK, "荷塘月色", COURSE, Map.of())));
        index.results.put(SearchType.QUESTION, page(document(
                SearchType.QUESTION, QUESTION, "结构化面试题", null, Map.of())));
        index.results.put(SearchType.REPORT, page(document(
                SearchType.REPORT, REPORT, "报告", COURSE, Map.of())));

        SearchResponse response = service.search(
                STUDENT, Set.of("teacher"), "数学", "all", 1, 20);

        assertThat(response.groups()).extracting("type")
                .containsExactly("course", "task", "question");
        assertThat(index.calls).doesNotContain(SearchType.REPORT);
        assertThat(urlOf(response, "task"))
                .isEqualTo("/teacher/courses/" + COURSE + "/tasks/" + TASK);
        assertThat(urlOf(response, "question")).isEqualTo("/teacher/question-bank");
    }

    @Test
    void blankQueryReturnsEmptyWithoutCallingElasticsearch() {
        SearchResponse response = service.search(
                STUDENT, Set.of("student"), "   ", "all", 1, 20);

        assertThat(response.total()).isZero();
        assertThat(response.groups()).isEmpty();
        assertThat(index.calls).isEmpty();
    }

    @Test
    void adminIsRejected() {
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("admin"), "数学", "all", 1, 20))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void studentRequestingTeacherOnlyTypeGetsEmptyResult() {
        SearchResponse response = service.search(
                STUDENT, Set.of("student"), "题", "question", 1, 20);

        assertThat(response.total()).isZero();
        assertThat(response.groups()).isEmpty();
        assertThat(index.calls).isEmpty();
    }

    @Test
    void rejectsInvalidPagingAndType() {
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "all", 0, 20))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "all", 1, 0))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "all", 1, 51))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "students", 1, 20))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "x".repeat(201), "all", 1, 20))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "all", 1_000_000, 20))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void elasticsearchUnavailableIsPropagated() {
        index.unavailable = true;

        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "all", 1, 20))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.SEARCH_UNAVAILABLE);
    }

    @Test
    void pageBeyondResultWindowRequiresCursor() {
        assertThatThrownBy(() -> service.search(
                STUDENT, Set.of("student"), "数学", "course", 1001, 10))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void deepPageUsesSearchAfterCursor() {
        SearchDocument document = document(
                SearchType.COURSE, COURSE, "深分页演示课程 000000001", null, Map.of());
        List<Object> sort = List.of(3.5, "2026-12-05T10:00:00Z", COURSE.toString());
        List<SearchHit> hits = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            hits.add(new SearchHit(document, Map.of(), sort));
        }
        index.results.put(SearchType.COURSE, new SearchPageResult(100_000, hits, 4));

        SearchResponse first = service.search(
                STUDENT, Set.of("student"), "深分页", "course", 1000, 10);

        assertThat(first.page()).isEqualTo(1000);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isNotBlank();

        SearchResponse second = service.search(
                STUDENT, Set.of("student"), "深分页", "course", 1, 10, first.nextCursor());

        assertThat(second.page()).isEqualTo(1001);
        assertThat(second.hasMore()).isTrue();
        assertThat(index.searchAfters).containsExactly(null, sort);
    }

    private static SearchDocument document(
            SearchType type, UUID id, String title, UUID courseId, Map<String, Object> meta) {
        return new SearchDocument(
                id,
                type.code(),
                SCHOOL,
                title,
                "描述",
                "",
                "active",
                false,
                Instant.parse("2026-12-05T10:00:00Z"),
                courseId,
                meta.get("course_name") instanceof String value ? value : null,
                List.of(),
                List.of(),
                List.of(),
                null,
                type == SearchType.TEMPLATE ? ACCOUNT : null,
                meta);
    }

    private static SearchPageResult page(SearchDocument document) {
        return new SearchPageResult(1, List.of(new SearchHit(document, Map.of())), 5);
    }

    private static String urlOf(SearchResponse response, String type) {
        return response.groups().stream()
                .filter(group -> group.type().equals(type))
                .findFirst()
                .orElseThrow()
                .items()
                .getFirst()
                .url();
    }

    private static final class FakeIndex implements SearchIndexPort {
        private final Map<SearchType, SearchPageResult> results = new EnumMap<>(SearchType.class);
        private final List<SearchType> calls = new ArrayList<>();
        private final List<List<Object>> searchAfters = new ArrayList<>();
        private boolean unavailable;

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
            calls.add(type);
            searchAfters.add(searchAfter);
            if (unavailable) {
                throw new DomainException(ErrorCode.SEARCH_UNAVAILABLE, "搜索暂不可用");
            }
            return results.getOrDefault(type, SearchPageResult.empty());
        }

        @Override
        public void ensureIndices() {
        }

        @Override
        public void upsert(SearchType type, SearchDocument document) {
        }

        @Override
        public void delete(SearchType type, UUID id) {
        }

        @Override
        public String createRebuildIndex(SearchType type) {
            return type.alias();
        }

        @Override
        public void upsertInto(SearchType type, String physicalIndex, SearchDocument document) {
        }

        @Override
        public void switchAlias(SearchType type, String physicalIndex) {
        }

        @Override
        public void refresh(SearchType type) {
        }
    }
}
