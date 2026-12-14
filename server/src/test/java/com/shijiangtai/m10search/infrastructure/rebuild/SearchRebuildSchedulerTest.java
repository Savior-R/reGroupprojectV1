package com.shijiangtai.m10search.infrastructure.rebuild;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shijiangtai.m10search.application.index.SearchIndexerService;
import com.shijiangtai.m10search.application.index.SearchReindexSummary;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.m10search.infrastructure.config.SearchRebuildProperties;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SearchRebuildSchedulerTest {

    @Test
    void blankTypesRebuildAllAndCleanup() {
        SearchIndexerService indexer = mock(SearchIndexerService.class);
        when(indexer.reindexAll())
                .thenReturn(new SearchReindexSummary(Map.of("course", 1), 1));
        SearchRebuildScheduler scheduler = new SearchRebuildScheduler(
                indexer, properties("", true));

        scheduler.rebuild();

        verify(indexer).reindexAll();
        verify(indexer).cleanupOldIndices();
    }

    @Test
    void configuredTypesOnlyRebuildThoseTypes() {
        SearchIndexerService indexer = mock(SearchIndexerService.class);
        when(indexer.reindex(SearchType.COURSE))
                .thenReturn(new SearchReindexSummary(Map.of("course", 2), 1));
        SearchRebuildScheduler scheduler = new SearchRebuildScheduler(
                indexer, properties("course,unknown", false));

        scheduler.rebuild();

        verify(indexer).reindex(SearchType.COURSE);
        verify(indexer, never()).reindexAll();
        verify(indexer, never()).cleanupOldIndices();
    }

    private static SearchRebuildProperties properties(String types, boolean cleanup) {
        return new SearchRebuildProperties(
                true, Duration.ofMinutes(30), Duration.ofSeconds(60), types, cleanup);
    }
}
