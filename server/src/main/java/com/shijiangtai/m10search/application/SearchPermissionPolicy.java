package com.shijiangtai.m10search.application;

import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchScope;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Role → search scope and mandatory ES filters (18 §4).
 *
 * <p>The client never supplies permission fields; every query is filtered from
 * the authenticated account. Counts and groups therefore cannot leak records
 * the account is not allowed to see.
 */
@Component
public class SearchPermissionPolicy {

    public SearchScope scopeFor(Set<String> roles) {
        boolean student = roles != null && roles.contains("student");
        boolean teacher = roles != null && roles.contains("teacher");
        SearchScope scope = new SearchScope(student, teacher);
        if (!scope.canSearch()) {
            throw new DomainException(ErrorCode.FORBIDDEN, "搜索仅对学生 / 教师开放");
        }
        return scope;
    }

    /** Parse `type`; empty / `all` means every type allowed for the scope. */
    public Optional<SearchType> requestedType(String value) {
        if (value == null || value.isBlank() || "all".equalsIgnoreCase(value.trim())) {
            return Optional.empty();
        }
        return Optional.of(SearchType.fromCode(value)
                .orElseThrow(() -> new DomainException(
                        ErrorCode.VALIDATION_ERROR,
                        "type 必须是 all / course / task / report / question / template")));
    }

    public List<SearchType> allowedTypes(Optional<SearchType> requested, SearchScope scope) {
        List<SearchType> allowed = SearchType.ordered().stream()
                .filter(type -> isAllowed(type, scope))
                .toList();
        if (requested.isEmpty()) {
            return allowed;
        }
        SearchType type = requested.get();
        return allowed.contains(type) ? List.of(type) : List.of();
    }

    public boolean isAllowed(SearchType type, SearchScope scope) {
        return switch (type) {
            case COURSE, TASK, TEMPLATE -> scope.canSearch();
            case REPORT -> scope.student();
            case QUESTION -> scope.teacher();
        };
    }

    /**
     * Mandatory filter clauses for one index. School isolation is always
     * present; role-specific ownership clauses are added on top.
     */
    public List<SearchFilter> filters(
            SearchType type, SearchScope scope, CurrentUser user) {
        UUID schoolId = user.schoolId().value();
        UUID accountId = user.accountId().value();
        List<SearchFilter> filters = new ArrayList<>();
        filters.add(SearchFilter.term("school_id", schoolId.toString()));
        filters.add(SearchFilter.term("deleted", false));

        switch (type) {
            case COURSE -> {
                filters.add(SearchFilter.term("status", "active"));
                if (scope.teacher() && !scope.student()) {
                    filters.add(SearchFilter.term(
                            "teacher_account_ids", accountId.toString()));
                }
            }
            case TASK -> {
                SearchFilter assigned = SearchFilter.term(
                        "assignee_account_ids", accountId.toString());
                SearchFilter taught = SearchFilter.term(
                        "teacher_account_ids", accountId.toString());
                if (scope.student() && scope.teacher()) {
                    filters.add(SearchFilter.anyOf(assigned, taught));
                } else if (scope.student()) {
                    filters.add(assigned);
                } else {
                    filters.add(taught);
                }
            }
            case REPORT ->
                    filters.add(SearchFilter.term(
                            "student_account_id", accountId.toString()));
            case QUESTION -> filters.add(SearchFilter.term("status", "active"));
            case TEMPLATE -> {
                filters.add(SearchFilter.term("status", "active"));
                filters.add(SearchFilter.term("owner_account_id", accountId.toString()));
            }
        }
        return List.copyOf(filters);
    }

    /** Stable role codes from a JWT `roles` claim or fallback authorities. */
    public static Set<String> normalizeRoles(Set<String> roles) {
        if (roles == null) {
            return Set.of();
        }
        return roles.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(value -> value.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
