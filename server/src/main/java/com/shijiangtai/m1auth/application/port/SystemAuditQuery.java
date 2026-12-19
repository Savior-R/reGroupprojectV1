package com.shijiangtai.m1auth.application.port;

import com.shijiangtai.m1auth.application.SystemAuditView;
import java.time.Instant;
import java.util.List;

/** 系统管理员只读审计查询端口（跨 schema 只读查询既有审计表）。 */
public interface SystemAuditQuery {

    List<SystemAuditView.Entry> query(
            String category,
            Instant from,
            Instant to,
            String keyword,
            int limit);
}
