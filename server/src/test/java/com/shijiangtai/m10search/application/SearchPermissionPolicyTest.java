package com.shijiangtai.m10search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m10search.domain.SearchFilter;
import com.shijiangtai.m10search.domain.SearchScope;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.domain.SchoolId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SearchPermissionPolicyTest {

    private static final UUID SCHOOL = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID ACCOUNT = UUID.fromString("20000000-0000-0000-0000-000000000020");
    private static final CurrentUser USER = new CurrentUser(
            new AccountId(ACCOUNT), new SchoolId(SCHOOL), AccountType.STUDENT);

    private final SearchPermissionPolicy policy = new SearchPermissionPolicy();

    @Test
    void studentSeesAllSchoolCoursesAndOwnTasksReportsTemplates() {
        SearchScope scope = policy.scopeFor(Set.of("student"));

        assertThat(policy.allowedTypes(Optional.empty(), scope)).containsExactly(
                SearchType.COURSE, SearchType.TASK, SearchType.REPORT, SearchType.TEMPLATE);

        List<SearchFilter> courses = policy.filters(SearchType.COURSE, scope, USER);
        assertThat(fields(courses)).contains("school_id", "deleted", "status");
        assertThat(fields(courses)).doesNotContain("teacher_account_ids");

        List<SearchFilter> tasks = policy.filters(SearchType.TASK, scope, USER);
        assertThat(fields(tasks)).contains("assignee_account_ids");
        assertThat(fields(tasks)).doesNotContain("teacher_account_ids");

        List<SearchFilter> reports = policy.filters(SearchType.REPORT, scope, USER);
        assertThat(fields(reports)).contains("student_account_id");
    }

    @Test
    void teacherSeesOwnCoursesTasksAndSchoolQuestionsButNotReports() {
        SearchScope scope = policy.scopeFor(Set.of("teacher"));

        assertThat(policy.allowedTypes(Optional.empty(), scope)).containsExactly(
                SearchType.COURSE, SearchType.TASK, SearchType.QUESTION, SearchType.TEMPLATE);
        assertThat(policy.allowedTypes(Optional.of(SearchType.REPORT), scope)).isEmpty();

        assertThat(fields(policy.filters(SearchType.COURSE, scope, USER)))
                .contains("teacher_account_ids");
        assertThat(fields(policy.filters(SearchType.TASK, scope, USER)))
                .contains("teacher_account_ids")
                .doesNotContain("assignee_account_ids");
        assertThat(fields(policy.filters(SearchType.QUESTION, scope, USER)))
                .contains("school_id", "status")
                .doesNotContain("student_account_id");
    }

    @Test
    void multiRoleTaskFilterUnionsAssignedAndTaught() {
        SearchScope scope = policy.scopeFor(Set.of("student", "teacher"));
        List<SearchFilter> filters = policy.filters(SearchType.TASK, scope, USER);

        assertThat(filters).anyMatch(filter -> filter instanceof SearchFilter.AnyOf);
        SearchFilter.AnyOf anyOf = (SearchFilter.AnyOf) filters.stream()
                .filter(SearchFilter.AnyOf.class::isInstance)
                .findFirst()
                .orElseThrow();
        assertThat(fields(anyOf.filters()))
                .contains("assignee_account_ids", "teacher_account_ids");
    }

    @Test
    void adminHasNoSearchScope() {
        assertThatThrownBy(() -> policy.scopeFor(Set.of("admin")))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void rejectsUnknownType() {
        assertThatThrownBy(() -> policy.requestedType("students"))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    private static List<String> fields(List<SearchFilter> filters) {
        return filters.stream()
                .filter(SearchFilter.Term.class::isInstance)
                .map(SearchFilter.Term.class::cast)
                .map(SearchFilter.Term::field)
                .toList();
    }
}
