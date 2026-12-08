package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.application.view.SearchGroupView;
import com.shijiangtai.m10search.application.view.SearchItemView;
import com.shijiangtai.m10search.application.view.SearchResponse;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchScope;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.m10search.infrastructure.config.SearchProperties;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * M10 search use case (02 §4.9 / 18 §6.1).
 *
 * <p>The API only reads Elasticsearch. It never falls back to PostgreSQL, so a
 * broken index cannot turn into expensive cross-schema queries on the request
 * path. Counts, groups and highlights are all produced from permission-filtered
 * ES results.
 *
 * <p>Pages within the Elasticsearch result window use `from + size`. Deeper
 * pages use `search_after` with an opaque cursor, which avoids the expensive
 * deep offsets that would otherwise force ES to materialize every skipped hit.
 */
@Service
public class SearchApplicationService {

    private static final Logger log = LoggerFactory.getLogger(SearchApplicationService.class);
    private static final int MAX_QUERY_LENGTH = 200;
    private static final int MAX_PAGE_SIZE = 50;

    private final SearchIndexPort index;
    private final SearchPermissionPolicy policy;
    private final SearchCursorCodec cursorCodec;
    private final int maxResultWindow;

    @Autowired
    public SearchApplicationService(
            SearchIndexPort index,
            SearchPermissionPolicy policy,
            SearchCursorCodec cursorCodec,
            SearchProperties properties) {
        this(index, policy, cursorCodec, properties.maxResultWindow());
    }

    /** Test / legacy constructor: same limits as the default configuration. */
    SearchApplicationService(SearchIndexPort index, SearchPermissionPolicy policy) {
        this(index, policy, new SearchCursorCodec(JsonMapper.builder().build()), 10_000);
    }

    private SearchApplicationService(
            SearchIndexPort index,
            SearchPermissionPolicy policy,
            SearchCursorCodec cursorCodec,
            int maxResultWindow) {
        this.index = index;
        this.policy = policy;
        this.cursorCodec = cursorCodec;
        this.maxResultWindow = Math.max(100, maxResultWindow);
    }

    public SearchResponse search(
            CurrentUser user,
            Set<String> roles,
            String rawQuery,
            String rawType,
            int page,
            int size) {
        return search(user, roles, rawQuery, rawType, page, size, null);
    }

    public SearchResponse search(
            CurrentUser user,
            Set<String> roles,
            String rawQuery,
            String rawType,
            int page,
            int size,
            String rawCursor) {
        validatePage(page, size);
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new DomainException(ErrorCode.VALIDATION_ERROR, "搜索词不能超过 200 个字符");
        }

        SearchScope scope = policy.scopeFor(
                SearchPermissionPolicy.normalizeRoles(roles));
        Optional<SearchType> requested = policy.requestedType(rawType);
        if (query.isEmpty()) {
            return SearchResponse.empty(query, Math.max(1, page));
        }

        List<SearchType> types = policy.allowedTypes(requested, scope);
        if (types.isEmpty()) {
            return SearchResponse.empty(query, Math.max(1, page));
        }

        String typeCode = requested.map(SearchType::code).orElse("all");
        String fingerprint = SearchCursorCodec.fingerprint(
                query, typeCode, size, user, scope);
        int effectivePage = page;
        SearchCursor cursor = null;
        if (rawCursor != null && !rawCursor.isBlank()) {
            cursor = cursorCodec.decode(rawCursor);
            if (!fingerprint.equals(cursor.fingerprint())) {
                throw new DomainException(
                        ErrorCode.VALIDATION_ERROR, "分页游标与当前搜索条件不匹配");
            }
            effectivePage = cursor.page();
        } else {
            long fromLong = (long) (page - 1) * size;
            if (fromLong + size > maxResultWindow) {
                throw new DomainException(
                        ErrorCode.VALIDATION_ERROR,
                        "page 超出普通分页范围，请使用上一页返回的 next_cursor 继续深分页");
            }
        }

        long started = System.nanoTime();
        int from = cursor == null
                ? (int) Math.max(0, (long) (effectivePage - 1) * size)
                : 0;
        List<SearchGroupView> groups = new ArrayList<>();
        Map<String, List<Object>> nextAfter = new LinkedHashMap<>();
        Map<String, Long> totals = new LinkedHashMap<>();
        long total = 0;
        long esTook = 0;
        boolean hasMore = false;

        for (SearchType type : types) {
            List<Object> searchAfter = null;
            if (cursor != null) {
                searchAfter = cursor.after().get(type.code());
                if (searchAfter == null || searchAfter.isEmpty()) {
                    // This group was exhausted on an earlier deep page. Use the
                    // exact total captured in the cursor instead of re-querying.
                    long knownTotal = cursor.totals().getOrDefault(type.code(), 0L);
                    total += knownTotal;
                    totals.put(type.code(), knownTotal);
                    if (knownTotal > 0) {
                        // Keep the type count visible on later cursor pages even
                        // though this page has no items for it.
                        groups.add(new SearchGroupView(
                                type.code(), type.label(), knownTotal, List.of()));
                    }
                    continue;
                }
            }

            List<SearchFilter> filters = policy.filters(type, scope, user);
            SearchPageResult result = index.search(
                    type, query, filters, from, size, searchAfter);
            total += result.total();
            esTook += result.tookMs();
            totals.put(type.code(), result.total());
            if (result.total() > 0) {
                groups.add(new SearchGroupView(
                        type.code(),
                        type.label(),
                        result.total(),
                        result.hits().stream()
                                .map(hit -> itemView(hit, scope))
                                .toList()));
            }

            List<Object> lastSort = result.hits().isEmpty()
                    ? List.of()
                    : result.hits().getLast().sortValues();
            boolean nextPage = result.hits().size() == size
                    && !lastSort.isEmpty()
                    && effectivePage * (long) size < result.total();
            nextAfter.put(type.code(), nextPage ? lastSort : List.of());
            hasMore |= nextPage;
        }

        String nextCursor = hasMore
                ? cursorCodec.encode(new SearchCursor(
                        SearchCursor.CURRENT_VERSION,
                        fingerprint,
                        effectivePage + 1,
                        nextAfter,
                        totals))
                : null;
        long tookMs = Math.max(esTook, (System.nanoTime() - started) / 1_000_000);
        // Never log the query text: reports may contain personal content (18 §9).
        log.info("search query_length={} type={} roles={} page={} cursor={} total={} took_ms={}",
                query.length(), typeCode, scope, effectivePage, cursor != null, total, tookMs);
        return new SearchResponse(
                query,
                groups,
                total,
                tookMs,
                effectivePage,
                nextCursor != null,
                nextCursor);
    }

    private SearchItemView itemView(SearchHit hit, SearchScope scope) {
        SearchDocument document = hit.document();
        SearchType type = SearchType.fromCode(document.type()).orElse(SearchType.COURSE);
        return new SearchItemView(
                document.id().toString(),
                type.code(),
                document.title(),
                document.description(),
                hit.highlight(),
                url(type, document, scope),
                document.meta());
    }

    private static String url(SearchType type, SearchDocument document, SearchScope scope) {
        return switch (type) {
            case COURSE -> "/courses/" + document.id();
            case TASK -> taskUrl(document, scope);
            case REPORT -> "/evaluations/" + document.id() + "/report";
            case QUESTION -> "/teacher/question-bank";
            case TEMPLATE -> templateUrl(document, scope);
        };
    }

    private static String taskUrl(SearchDocument document, SearchScope scope) {
        if (scope.student()) {
            return "/student/tasks/" + document.id();
        }
        if (document.courseId() == null) {
            return "/courses";
        }
        return "/teacher/courses/" + document.courseId() + "/tasks/" + document.id();
    }

    private static String templateUrl(SearchDocument document, SearchScope scope) {
        Object ownerRole = document.meta().get("owner_role");
        boolean studentOwned = "student".equals(ownerRole);
        if (studentOwned || (scope.student() && !scope.teacher())) {
            return "/student/training/my-templates/" + document.id() + "/edit";
        }
        return "/teacher/training/templates/" + document.id();
    }

    private static void validatePage(int page, int size) {
        if (page < 1) {
            throw new DomainException(ErrorCode.VALIDATION_ERROR, "page 必须大于等于 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new DomainException(
                    ErrorCode.VALIDATION_ERROR,
                    "size 必须在 1 到 " + MAX_PAGE_SIZE + " 之间");
        }
    }
}
