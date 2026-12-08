package com.shijiangtai.m10search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m10search.domain.SearchScope;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.domain.SchoolId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SearchCursorCodecTest {

    private static final CurrentUser STUDENT = new CurrentUser(
            new AccountId(UUID.fromString("20000000-0000-0000-0000-000000000020")),
            new SchoolId(UUID.fromString("10000000-0000-0000-0000-000000000001")),
            AccountType.STUDENT);

    private final SearchCursorCodec codec =
            new SearchCursorCodec(JsonMapper.builder().build());

    @Test
    void roundTripsDeepPaginationState() {
        SearchCursor cursor = new SearchCursor(
                1,
                "fingerprint",
                1001,
                Map.of("course", List.of(3.5, "2026-12-05T10:00:00Z",
                        "30000000-0000-0000-0000-000000000001")),
                Map.of("course", 10_000_000L));

        SearchCursor decoded = codec.decode(codec.encode(cursor));

        assertThat(decoded.page()).isEqualTo(1001);
        assertThat(decoded.fingerprint()).isEqualTo("fingerprint");
        assertThat(decoded.after().get("course")).containsExactly(
                3.5, "2026-12-05T10:00:00Z",
                "30000000-0000-0000-0000-000000000001");
        assertThat(decoded.totals()).containsEntry("course", 10_000_000L);
    }

    @Test
    void rejectsMalformedCursor() {
        assertThatThrownBy(() -> codec.decode("not-a-cursor"))
                .isInstanceOf(DomainException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void fingerprintChangesWithQueryAccountOrScope() {
        SearchScope student = new SearchScope(true, false);
        String base = SearchCursorCodec.fingerprint(
                "数学", "course", 10, STUDENT, student);

        assertThat(SearchCursorCodec.fingerprint(
                "语文", "course", 10, STUDENT, student)).isNotEqualTo(base);
        assertThat(SearchCursorCodec.fingerprint(
                "数学", "course", 20, STUDENT, student)).isNotEqualTo(base);
        assertThat(SearchCursorCodec.fingerprint(
                "数学", "course", 10, STUDENT, new SearchScope(true, true)))
                .isNotEqualTo(base);
    }
}
