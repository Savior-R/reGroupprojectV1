package com.shijiangtai.shared.infrastructure.web;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * REST API 幂等键配置（02 §8.4）。
 *
 * @param ttl 成功响应缓存时长，默认 24 小时
 * @param inProgressTimeout 预留后超过该时长仍未完成视为进程异常退出，可被后续请求接管
 */
@ConfigurationProperties(prefix = "app.idempotency")
public record IdempotencyProperties(Duration ttl, Duration inProgressTimeout) {

    public IdempotencyProperties {
        ttl = ttl == null || ttl.isZero() || ttl.isNegative() ? Duration.ofHours(24) : ttl;
        inProgressTimeout = inProgressTimeout == null
                || inProgressTimeout.isZero()
                || inProgressTimeout.isNegative()
                ? Duration.ofMinutes(5)
                : inProgressTimeout;
    }
}
