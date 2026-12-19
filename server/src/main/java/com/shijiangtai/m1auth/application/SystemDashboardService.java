package com.shijiangtai.m1auth.application;

import com.shijiangtai.m1auth.application.port.SystemDashboardQuery;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Clock;
import org.springframework.stereotype.Service;

/** 系统管理员数据大屏查询（20 §3；仅聚合统计）。 */
@Service
public class SystemDashboardService {

    public static final int DEFAULT_DAYS = 7;
    public static final int MAX_DAYS = 90;

    private final SystemDashboardQuery query;
    private final Clock clock;

    public SystemDashboardService(SystemDashboardQuery query, Clock clock) {
        this.query = query;
        this.clock = clock;
    }

    public SystemDashboardView overview(Integer days) {
        int rangeDays = days == null ? DEFAULT_DAYS : days;
        if (rangeDays < 1 || rangeDays > MAX_DAYS) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "days 必须在 1—90 之间");
        }
        return query.overview(rangeDays, clock.instant());
    }
}
