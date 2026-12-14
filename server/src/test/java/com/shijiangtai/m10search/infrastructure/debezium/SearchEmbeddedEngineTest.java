package com.shijiangtai.m10search.infrastructure.debezium;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.application.index.SourceTable;
import com.shijiangtai.m10search.infrastructure.config.SearchEmbeddedProperties;
import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class SearchEmbeddedEngineTest {

    private static final UUID COURSE = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID TASK = UUID.fromString("30000000-0000-0000-0000-000000000002");

    @Test
    void courseKeyMapsToSourceTable() {
        SearchIndexerService indexer = mock(SearchIndexerService.class);
        SearchEmbeddedEngine engine = engine(indexer);

        engine.handleKey("shijiangtai.m2_course.courses", "{\"id\":\"" + COURSE + "\"}");

        verify(indexer).apply(SourceTable.COURSES, COURSE);
    }

    @Test
    void compositeAssignmentKeyUsesTaskId() {
        SearchIndexerService indexer = mock(SearchIndexerService.class);
        SearchEmbeddedEngine engine = engine(indexer);

        engine.handleKey("shijiangtai.m3_classroom.task_assignments",
                "{\"task_id\":\"" + TASK + "\",\"student_account_id\":\""
                        + UUID.randomUUID() + "\"}");

        verify(indexer).apply(SourceTable.TASK_ASSIGNMENTS, TASK);
    }

    @Test
    void payloadWrapperIsUnwrapped() {
        SearchIndexerService indexer = mock(SearchIndexerService.class);
        SearchEmbeddedEngine engine = engine(indexer);

        engine.handleKey("shijiangtai.m2_course.courses",
                "{\"payload\":{\"id\":\"" + COURSE + "\"}}");

        verify(indexer).apply(SourceTable.COURSES, COURSE);
    }

    @Test
    void unknownTopicIsIgnored() {
        SearchIndexerService indexer = mock(SearchIndexerService.class);
        SearchEmbeddedEngine engine = engine(indexer);

        engine.handleKey("shijiangtai.m2_course.unknown", "{\"id\":\"" + COURSE + "\"}");

        verifyNoInteractions(indexer);
    }

    private static SearchEmbeddedEngine engine(SearchIndexerService indexer) {
        SearchEmbeddedProperties properties = new SearchEmbeddedProperties(
                true, "localhost", 5432, "shijiangtai", "shijiangtai", "secret",
                "slot", "publication", "shijiangtai", "initial",
                "/tmp/m10-test", false, "", "");
        SearchProperties searchProperties = new SearchProperties(
                "http://localhost:9200", Duration.ofSeconds(1), Duration.ofSeconds(1),
                10_000, new SearchProperties.Indexer(
                        false, "", "shijiangtai\\..*", "group", false, 200));
        return new SearchEmbeddedEngine(
                indexer, properties, searchProperties, new ObjectMapper());
    }
}
