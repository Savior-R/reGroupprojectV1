package com.shijiangtai.m1auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.m1auth.application.port.SystemDashboardQuery;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SystemDashboardServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-15T08:00:00Z");

    @Test
    void defaultsToSevenDaysAndPassesClockInstant() {
        AtomicInteger seenDays = new AtomicInteger();
        SystemDashboardService service = new SystemDashboardService((days, generatedAt) -> {
            seenDays.set(days);
            assertThat(generatedAt).isEqualTo(NOW);
            return view(days, generatedAt);
        }, Clock.fixed(NOW, ZoneOffset.UTC));

        SystemDashboardView result = service.overview(null);

        assertThat(seenDays.get()).isEqualTo(7);
        assertThat(result.days()).isEqualTo(7);
        assertThat(result.generatedAt()).isEqualTo(NOW);
    }

    @Test
    void acceptsValidRange() {
        SystemDashboardService service = new SystemDashboardService(
                (days, generatedAt) -> view(days, generatedAt),
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(service.overview(30).days()).isEqualTo(30);
        assertThat(service.overview(1).days()).isEqualTo(1);
        assertThat(service.overview(90).days()).isEqualTo(90);
    }

    @Test
    void rejectsOutOfRangeDays() {
        SystemDashboardService service = new SystemDashboardService(
                (days, generatedAt) -> view(days, generatedAt),
                Clock.fixed(NOW, ZoneOffset.UTC));

        for (int days : new int[] {0, -1, 91}) {
            assertThatThrownBy(() -> service.overview(days))
                    .isInstanceOf(DomainException.class)
                    .extracting(error -> ((DomainException) error).code())
                    .isEqualTo(ErrorCode.INVALID_ARGUMENT);
        }
    }

    private static SystemDashboardView view(int days, Instant generatedAt) {
        return new SystemDashboardView(
                generatedAt,
                days,
                new SystemDashboardView.Counts(
                        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                new SystemDashboardView.Trends(List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(),
                List.of(),
                List.of(),
                List.of(new SystemDashboardView.SchoolRanking(
                        UUID.fromString("00000000-0000-0000-0000-000000000001"),
                        "测试学校", 0, 0, 0)));
    }
}
