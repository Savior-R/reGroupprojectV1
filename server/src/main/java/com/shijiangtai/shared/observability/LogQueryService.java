package com.shijiangtai.shared.observability;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class LogQueryService {

    static final Set<String> ALLOWED_LEVELS = Set.of("DEBUG", "INFO", "WARN", "ERROR");
    static final int DEFAULT_LIMIT = 200;

    private static final Pattern TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final Pattern LEVEL = Pattern.compile("\\s(DEBUG|INFO|WARN|ERROR)\\s");
    private static final Pattern TRACE =
            Pattern.compile("(?:trace_id|request_id)=([A-Za-z0-9._-]{1,64})");

    private final LokiQueryPort loki;
    private final LogQueryProperties properties;
    private final Clock clock;

    @Autowired
    public LogQueryService(LokiQueryPort loki, LogQueryProperties properties) {
        this(loki, properties, Clock.systemUTC());
    }

    LogQueryService(LokiQueryPort loki, LogQueryProperties properties, Clock clock) {
        this.loki = loki;
        this.properties = properties;
        this.clock = clock;
    }

    public LogQueryResponse query(
            List<String> services,
            List<String> levels,
            String traceId,
            String keyword,
            String from,
            String to,
            Integer limit,
            String direction) {
        LogQuery query = normalize(services, levels, traceId, keyword, from, to, limit, direction);
        List<LokiQueryPort.LokiEntry> raw = loki.queryRange(
                LogQlBuilder.build(query), query.from(), query.to(), query.limit(), query.backward());
        List<LogEntryView> entries = new ArrayList<>();
        for (LokiQueryPort.LokiEntry entry : raw) {
            entries.add(toView(entry));
        }
        java.util.Comparator<LogEntryView> comparator = query.backward()
                ? (left, right) -> right.timestamp().compareTo(left.timestamp())
                : (left, right) -> left.timestamp().compareTo(right.timestamp());
        entries.sort(comparator);

        // backward 排序后最后一条最旧；forward 排序后最后一条最新。
        Instant nextTo = entries.isEmpty()
                ? null
                : entries.get(entries.size() - 1).timestamp();
        return new LogQueryResponse(entries, raw.size() >= query.limit(), nextTo);
    }

    private LogQuery normalize(
            List<String> services,
            List<String> levels,
            String traceId,
            String keyword,
            String from,
            String to,
            Integer limit,
            String direction) {
        Instant now = clock.instant();

        List<String> normalizedServices = distinct(services);
        if (normalizedServices.isEmpty()) {
            normalizedServices = properties.defaultServices();
        }
        for (String service : normalizedServices) {
            if (!properties.allowedServices().contains(service)) {
                throw new DomainException(ErrorCode.INVALID_ARGUMENT, "未知服务: " + service);
            }
        }

        List<String> normalizedLevels = distinct(levels).stream()
                .map(level -> level.toUpperCase(Locale.ROOT))
                .toList();
        for (String level : normalizedLevels) {
            if (!ALLOWED_LEVELS.contains(level)) {
                throw new DomainException(ErrorCode.INVALID_ARGUMENT, "未知级别: " + level);
            }
        }
        if (normalizedLevels.size() == ALLOWED_LEVELS.size()) {
            normalizedLevels = List.of();
        }

        String normalizedTrace = traceId == null || traceId.isBlank() ? null : traceId.trim();
        if (normalizedTrace != null && !TRACE_ID.matcher(normalizedTrace).matches()) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "trace_id 格式非法");
        }

        String normalizedKeyword = keyword == null ? null : CONTROL.matcher(keyword.trim()).replaceAll("");
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        if (normalizedKeyword != null && normalizedKeyword.length() > 200) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "keyword 过长");
        }

        Instant toInstant = to == null || to.isBlank() ? now : parseInstant(to, "to");
        Instant fromInstant = from == null || from.isBlank()
                ? toInstant.minus(Duration.ofHours(1))
                : parseInstant(from, "from");
        if (!fromInstant.isBefore(toInstant)) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "from 必须早于 to");
        }
        if (Duration.between(fromInstant, toInstant).compareTo(properties.maxRange()) > 0) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "时间范围不能超过 7 天");
        }
        if (toInstant.isAfter(now.plus(Duration.ofMinutes(1)))) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "to 不能晚于当前时间");
        }

        int effectiveLimit = limit == null
                ? DEFAULT_LIMIT
                : Math.max(1, Math.min(limit, properties.maxLimit()));
        String normalizedDirection = direction == null ? null : direction.trim();
        boolean backward = normalizedDirection == null
                || normalizedDirection.isBlank()
                || "backward".equalsIgnoreCase(normalizedDirection);
        if (!backward && !"forward".equalsIgnoreCase(normalizedDirection)) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "direction 只能是 backward / forward");
        }

        return new LogQuery(
                normalizedServices,
                normalizedLevels,
                normalizedTrace,
                normalizedKeyword,
                fromInstant,
                toInstant,
                effectiveLimit,
                backward);
    }

    private static Instant parseInstant(String value, String field) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, field + " 时间格式非法");
        }
    }

    private static List<String> distinct(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return List.copyOf(new LinkedHashSet<>(values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .toList()));
    }

    private static LogEntryView toView(LokiQueryPort.LokiEntry entry) {
        String level = null;
        Matcher levelMatcher = LEVEL.matcher(entry.line());
        if (levelMatcher.find()) {
            level = levelMatcher.group(1);
        }
        String trace = null;
        Matcher traceMatcher = TRACE.matcher(entry.line());
        if (traceMatcher.find()) {
            trace = traceMatcher.group(1);
        }
        return new LogEntryView(
                entry.timestamp(), entry.service(), entry.stream(), level, trace, entry.line());
    }
}
