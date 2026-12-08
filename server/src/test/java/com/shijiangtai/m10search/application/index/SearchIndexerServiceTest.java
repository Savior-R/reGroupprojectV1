package com.shijiangtai.m10search.application.index;

import static org.assertj.core.api.Assertions.assertThat;

import com.shijiangtai.m10search.application.SearchDocumentRepository;
import com.shijiangtai.m10search.application.SearchIndexPort;
import com.shijiangtai.m10search.application.SearchPageResult;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SearchIndexerServiceTest {

    private static final UUID SCHOOL = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID COURSE = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID TASK = UUID.fromString("30000000-0000-0000-0000-000000000002");
    private static final UUID REPORT = UUID.fromString("30000000-0000-0000-0000-000000000003");
    private static final UUID QUESTION = UUID.fromString("30000000-0000-0000-0000-000000000004");
    private static final UUID CATEGORY = UUID.fromString("30000000-0000-0000-0000-000000000006");

    private FakeRepository repository;
    private FakeIndex index;
    private SearchIndexerService service;

    @BeforeEach
    void setUp() {
        repository = new FakeRepository();
        index = new FakeIndex();
        SearchProperties properties = new SearchProperties(
                "http://localhost:9200",
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                10_000,
                new SearchProperties.Indexer(
                        false, "", "shijiangtai\\..*", "group", false, 200));
        service = new SearchIndexerService(index, repository, properties);
    }

    @Test
    void courseTeacherChangeRebuildsCourseAndItsTasks() {
        repository.put(document(SearchType.COURSE, COURSE, null));
        repository.put(document(SearchType.TASK, TASK, COURSE));
        repository.tasksByCourse.put(COURSE, List.of(TASK));

        service.apply(SourceTable.COURSE_TEACHERS, COURSE);

        assertThat(index.upserted).containsExactly(
                SearchType.COURSE + ":" + COURSE,
                SearchType.TASK + ":" + TASK);
    }

    @Test
    void taskAssignmentChangeUpsertsTask() {
        repository.put(document(SearchType.TASK, TASK, COURSE));

        service.apply(SourceTable.TASK_ASSIGNMENTS, TASK);

        assertThat(index.upserted).containsExactly(SearchType.TASK + ":" + TASK);
    }

    @Test
    void issueChangeRebuildsReport() {
        repository.put(document(SearchType.REPORT, REPORT, COURSE));

        service.apply(SourceTable.ISSUES, REPORT);

        assertThat(index.upserted).containsExactly(SearchType.REPORT + ":" + REPORT);
    }

    @Test
    void categoryChangeRebuildsItsQuestions() {
        repository.put(document(SearchType.QUESTION, QUESTION, null));
        repository.questionsByCategory.put(CATEGORY, List.of(QUESTION));

        service.apply(SourceTable.CATEGORIES, CATEGORY);

        assertThat(index.upserted).containsExactly(SearchType.QUESTION + ":" + QUESTION);
    }

    @Test
    void trainingRecordChangeRebuildsReportByRecordId() {
        repository.put(document(SearchType.REPORT, REPORT, COURSE));
        repository.evaluationByTrainingRecord.put(REPORT, REPORT);

        service.apply(SourceTable.TRAINING_RECORDS, REPORT);

        assertThat(index.upserted).containsExactly(SearchType.REPORT + ":" + REPORT);
    }

    @Test
    void missingSourceDeletesDocument() {
        service.apply(SourceTable.QUESTIONS, QUESTION);

        assertThat(index.deleted).containsExactly(SearchType.QUESTION + ":" + QUESTION);
    }

    @Test
    void reindexBuildsPhysicalIndexAndSwitchesAlias() {
        repository.put(document(SearchType.COURSE, COURSE, null));

        SearchReindexSummary summary = service.reindex(SearchType.COURSE);

        assertThat(summary.indexed()).containsEntry("course", 1);
        assertThat(index.createdRebuild).containsExactly(SearchType.COURSE);
        assertThat(index.upsertedInto).containsExactly(
                SearchType.COURSE + ":course_new:" + COURSE);
        assertThat(index.switched).containsExactly(SearchType.COURSE + ":course_new");
        assertThat(index.refreshed).containsExactly(SearchType.COURSE);
    }

    private static SearchDocument document(SearchType type, UUID id, UUID courseId) {
        return new SearchDocument(
                id,
                type.code(),
                SCHOOL,
                "title-" + id,
                "description",
                "",
                "active",
                false,
                Instant.parse("2026-12-05T10:00:00Z"),
                courseId,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                Map.of());
    }

    private static final class FakeRepository implements SearchDocumentRepository {
        private final Map<SearchType, Map<UUID, SearchDocument>> documents =
                new EnumMap<>(SearchType.class);
        private final Map<UUID, List<UUID>> tasksByCourse = new HashMap<>();
        private final Map<UUID, List<UUID>> questionsByCategory = new HashMap<>();
        private final Map<UUID, UUID> evaluationByTrainingRecord = new HashMap<>();

        void put(SearchDocument document) {
            documents.computeIfAbsent(
                    SearchType.fromCode(document.type()).orElseThrow(),
                    key -> new HashMap<>()).put(document.id(), document);
        }

        @Override
        public Optional<SearchDocument> find(SearchType type, UUID id) {
            return Optional.ofNullable(
                    documents.getOrDefault(type, Map.of()).get(id));
        }

        @Override
        public List<UUID> findIds(SearchType type, UUID after, int limit) {
            return documents.getOrDefault(type, Map.of()).keySet().stream()
                    .sorted()
                    .filter(id -> after == null || id.compareTo(after) > 0)
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<UUID> findTaskIdsByCourse(UUID courseId) {
            return tasksByCourse.getOrDefault(courseId, List.of());
        }

        @Override
        public List<UUID> findQuestionIdsByCategory(UUID categoryId) {
            return questionsByCategory.getOrDefault(categoryId, List.of());
        }

        @Override
        public Optional<UUID> findEvaluationIdByTrainingRecordId(UUID trainingRecordId) {
            return Optional.ofNullable(evaluationByTrainingRecord.get(trainingRecordId));
        }
    }

    private static final class FakeIndex implements SearchIndexPort {
        private final List<String> upserted = new ArrayList<>();
        private final List<String> deleted = new ArrayList<>();
        private final List<String> upsertedInto = new ArrayList<>();
        private final List<SearchType> createdRebuild = new ArrayList<>();
        private final List<String> switched = new ArrayList<>();
        private final List<SearchType> refreshed = new ArrayList<>();

        @Override
        public SearchPageResult search(
                SearchType type, String query, List<SearchFilter> filters, int from, int size) {
            return SearchPageResult.empty();
        }

        @Override
        public void ensureIndices() {
        }

        @Override
        public void upsert(SearchType type, SearchDocument document) {
            upserted.add(type + ":" + document.id());
        }

        @Override
        public void delete(SearchType type, UUID id) {
            deleted.add(type + ":" + id);
        }

        @Override
        public String createRebuildIndex(SearchType type) {
            createdRebuild.add(type);
            return type.code() + "_new";
        }

        @Override
        public void upsertInto(SearchType type, String physicalIndex, SearchDocument document) {
            upsertedInto.add(type + ":" + physicalIndex + ":" + document.id());
        }

        @Override
        public void switchAlias(SearchType type, String physicalIndex) {
            switched.add(type + ":" + physicalIndex);
        }

        @Override
        public void refresh(SearchType type) {
            refreshed.add(type);
        }
    }
}
