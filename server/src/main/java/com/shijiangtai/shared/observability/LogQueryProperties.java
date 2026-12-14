package com.shijiangtai.shared.observability;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.log-query")
public record LogQueryProperties(
        String baseUrl,
        Duration timeout,
        Duration maxRange,
        Integer maxLimit,
        List<String> allowedServices,
        List<String> defaultServices) {

    private static final List<String> BUILT_IN_ALLOWED = List.of(
            "app", "ai", "eval-worker", "nginx",
            "postgres", "redis", "minio", "elasticsearch",
            "kafka", "connect", "search-indexer");
    private static final List<String> BUILT_IN_DEFAULT = List.of("app", "ai", "eval-worker", "nginx");

    public LogQueryProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "http://localhost:3100" : baseUrl;
        timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
        maxRange = maxRange == null ? Duration.ofDays(7) : maxRange;
        maxLimit = maxLimit == null || maxLimit <= 0 ? 1000 : maxLimit;
        allowedServices = allowedServices == null || allowedServices.isEmpty()
                ? BUILT_IN_ALLOWED
                : List.copyOf(allowedServices);
        defaultServices = defaultServices == null || defaultServices.isEmpty()
                ? BUILT_IN_DEFAULT
                : List.copyOf(defaultServices);
    }
}
