package com.shijiangtai.m10search.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Lightweight search sync: periodic full rebuild scheduled inside the app.
 *
 * <p>This mode removes the Kafka / Kafka Connect / Debezium dependency for
 * single-machine demos. It trades CDC latency for a much smaller footprint;
 * the CDC pipeline stays available through the {@code search} Compose profile.
 */
@ConfigurationProperties(prefix = "m10.search.rebuild")
public record SearchRebuildProperties(
        boolean enabled,
        Duration interval,
        Duration initialDelay,
        String types,
        boolean cleanup) {

    public SearchRebuildProperties {
        interval = interval == null || interval.isZero() || interval.isNegative()
                ? Duration.ofMinutes(30) : interval;
        initialDelay = initialDelay == null || initialDelay.isNegative()
                ? Duration.ofSeconds(60) : initialDelay;
        types = types == null ? "" : types.trim();
    }
}
