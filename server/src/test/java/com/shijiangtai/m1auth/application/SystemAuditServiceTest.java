package com.shijiangtai.m1auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m1auth.application.port.SystemAuditQuery;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SystemAuditServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T08:00:00Z");

    @Test
    void defaultsLimitAndNormalizesCategoryKeywordAndTimes() {
        CapturingQuery query = new CapturingQuery();
        SystemAuditService service = new SystemAuditService(query, Clock.fixed(NOW, ZoneOffset.UTC));

        SystemAuditView result = service.list(
                " LOGIN ",
                "2026-12-18T00:00:00Z",
                "2026-12-19T00:00:00Z",
                "  sys\u0000admin  ",
                null);

        assertThat(result.generatedAt()).isEqualTo(NOW);
        assertThat(result.category()).isEqualTo("login");
        assertThat(result.limit()).isEqualTo(100);
        assertThat(query.category).isEqualTo("login");
        assertThat(query.from).isEqualTo(Instant.parse("2026-12-18T00:00:00Z"));
        assertThat(query.to).isEqualTo(Instant.parse("2026-12-19T00:00:00Z"));
        assertThat(query.keyword).isEqualTo("sysadmin");
        assertThat(query.limit).isEqualTo(100);
    }

    @Test
    void acceptsAllThreeCategoriesAndOptionalFilters() {
        CapturingQuery query = new CapturingQuery();
        SystemAuditService service = new SystemAuditService(query, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(service.list("course", null, null, null, 25).limit()).isEqualTo(25);
        assertThat(service.list("classroom", null, null, "   ", 500).category())
                .isEqualTo("classroom");
        assertThat(query.keyword).isNull();
    }

    @Test
    void rejectsInvalidCategoryLimitAndTimes() {
        SystemAuditService service = new SystemAuditService(
                new CapturingQuery(), Clock.fixed(NOW, ZoneOffset.UTC));

        assertInvalid(() -> service.list("other", null, null, null, null), "category");
        assertInvalid(() -> service.list("login", null, null, null, 0), "limit");
        assertInvalid(() -> service.list("login", null, null, null, 501), "limit");
        assertInvalid(() -> service.list("login", "not-a-time", null, null, null), "from");
        assertInvalid(() -> service.list("login", null, "bad", null, null), "to");
        assertInvalid(() -> service.list(
                "login", "2026-12-19T00:00:00Z", "2026-12-18T00:00:00Z", null, null), "from");
        assertInvalid(() -> service.list(
                "login", "2026-12-18T00:00:00Z", "2026-12-18T00:00:00Z", null, null), "from");
        assertInvalid(() -> service.list("login", null, null, "x".repeat(201), null), "keyword");
    }

    private static void assertInvalid(Runnable action, String messagePart) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DomainException.class)
                .extracting(error -> ((DomainException) error).code())
                .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        assertThatThrownBy(action::run)
                .isInstanceOf(DomainException.class)
                .hasMessageContaining(messagePart);
    }

    private static final class CapturingQuery implements SystemAuditQuery {
        private String category;
        private Instant from;
        private Instant to;
        private String keyword;
        private int limit;

        @Override
        public List<SystemAuditView.Entry> query(
                String category, Instant from, Instant to, String keyword, int limit) {
            this.category = category;
            this.from = from;
            this.to = to;
            this.keyword = keyword;
            this.limit = limit;
            List<SystemAuditView.Entry> entries = new ArrayList<>();
            entries.add(new SystemAuditView.Entry(
                    UUID.fromString("00000000-0000-0000-0000-000000000001"),
                    category,
                    NOW,
                    "sysadmin",
                    "login",
                    "登录成功（密码）",
                    Map.of("success", true)));
            return entries;
        }
    }
}
