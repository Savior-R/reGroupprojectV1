package com.shijiangtai.m1auth.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * M1 配置（03 §3.2 / §3.10）。真实值来自 {@code server/.env}（不进仓库）或环境变量。
 */
@ConfigurationProperties(prefix = "m1")
public record M1Properties(
        Jwt jwt,
        EmailCode emailCode,
        Mail mail,
        Wechat wechat,
        Oauth oauth,
        Retention retention,
        Anomaly anomaly) {

    /** JWT：HS256，2 小时（02 §2.1）。 */
    public record Jwt(String secret, Duration ttl) {
    }

    /** 邮箱验证码：5 分钟、5 次尝试、60 秒重发、邮箱 5 次/小时、IP 20 次/小时（FR-M1-09）。 */
    public record EmailCode(
            String secret,
            Duration ttl,
            int maxAttempts,
            Duration resendInterval,
            int emailHourlyLimit,
            int ipHourlyLimit) {
    }

    /** 邮件：mock=true 走 MockMailSender，不真实发信。 */
    public record Mail(boolean mock, String from) {
    }

    /** 微信开放平台：无资质时 mock=true 走 MockWeChatProvider。 */
    public record Wechat(String appId, String appSecret, String redirectUri, boolean mock) {
    }

    /** OAuth state / ticket 有效期，默认 5 分钟。 */
    public record Oauth(Duration stateTtl, Duration ticketTtl) {
    }

    /**
     * 数据保留期清理（方案 A）：审计 180 天、已消费验证码 30 天、过期未消费验证码立即清。
     *
     * <p>{@code batchSize} 控制单批删除行数，避免长事务锁表；一次 sweep 循环到不足一批为止。
     */
    public record Retention(
            Boolean enabled,
            Duration initialDelay,
            Duration interval,
            Integer auditDays,
            Integer codeDays,
            Integer batchSize) {

        public Retention {
            enabled = enabled == null ? Boolean.TRUE : enabled;
            initialDelay = initialDelay == null ? Duration.ofMinutes(1) : initialDelay;
            interval = interval == null ? Duration.ofHours(24) : interval;
            auditDays = auditDays == null || auditDays <= 0 ? 180 : auditDays;
            codeDays = codeDays == null || codeDays <= 0 ? 30 : codeDays;
            batchSize = batchSize == null || batchSize <= 0 ? 500 : batchSize;
        }
    }

    /**
     * 异常登录检测（方案 B）：窗口内同账号同 IP 失败达阈值、或同账号多 IP 成功即告警。
     *
     * <p>窗口起点按 {@code windowMinutes} 对齐，保证重复扫描同窗口不会重复通知。
     */
    public record Anomaly(
            Boolean enabled,
            Duration initialDelay,
            Duration interval,
            Integer failureThreshold,
            Integer windowMinutes,
            Integer multiIpThreshold,
            Integer batchSize) {

        public Anomaly {
            enabled = enabled == null ? Boolean.TRUE : enabled;
            initialDelay = initialDelay == null ? Duration.ofMinutes(2) : initialDelay;
            interval = interval == null ? Duration.ofMinutes(10) : interval;
            failureThreshold = failureThreshold == null || failureThreshold <= 0
                    ? 10 : failureThreshold;
            windowMinutes = windowMinutes == null || windowMinutes <= 0
                    ? 10 : windowMinutes;
            multiIpThreshold = multiIpThreshold == null || multiIpThreshold <= 0
                    ? 3 : multiIpThreshold;
            batchSize = batchSize == null || batchSize <= 0 ? 200 : batchSize;
        }
    }
}
