package com.shijiangtai.m1auth.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 系统管理员只读审计视图（16 §12、20 §3.3）。
 *
 * <p>只读聚合既有业务审计表，不提供写操作；返回字段按类别放在 {@code detail}，
 * 不暴露 token、验证码、密码等敏感信息。
 */
public record SystemAuditView(
        Instant generatedAt,
        String category,
        int limit,
        List<Entry> entries) {

    public record Entry(
            UUID id,
            String category,
            Instant occurredAt,
            String actor,
            String action,
            String summary,
            Map<String, Object> detail) {
    }
}
