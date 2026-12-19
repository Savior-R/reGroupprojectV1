package com.shijiangtai.m1auth.application.port;

import com.shijiangtai.m1auth.application.SystemDashboardView;
import java.time.Instant;

/** 数据大屏只读聚合查询端口（跨 schema 只读统计）。 */
public interface SystemDashboardQuery {

    SystemDashboardView overview(int days, Instant generatedAt);
}
