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
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 日志查询服务：负责校验参数、把条件转成 LogQL、调用 Loki，最后整理成前端需要的日志列表。
 */
@Service
public class LogQueryService {

    // 前端只提供这 4 个级别；Python / PostgreSQL 等其他写法会在下面统一归类到这 4 类
    static final Set<String> ALLOWED_LEVELS = Set.of("DEBUG", "INFO", "WARN", "ERROR");
    static final int DEFAULT_LIMIT = 200;

    // trace_id 只允许字母、数字和 ._-，最长 64 位，防止把非法内容拼进查询语句
    private static final Pattern TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    // 移除关键字里的换行、制表符等控制字符，避免日志查询语句被破坏
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    // 从原始日志行中识别级别，兼容 Java、Python、uvicorn、PostgreSQL 的写法
    private static final Pattern LEVEL = Pattern.compile(
            "(?:^|\\s)(TRACE|DEBUG|INFO|LOG|WARN|WARNING|ERROR|CRITICAL|FATAL|PANIC)(?:\\s|:)");
    // 各种级别写法统一映射到 DEBUG / INFO / WARN / ERROR 四个标准级别
    private static final Map<String, String> LEVEL_ALIASES = Map.of(
            "TRACE", "DEBUG",
            "LOG", "INFO",
            "WARNING", "WARN",
            "CRITICAL", "ERROR",
            "FATAL", "ERROR",
            "PANIC", "ERROR");
    // 从日志内容中提取链路编号：兼容 trace_id=xxx 和 request_id=xxx
    private static final Pattern TRACE =
            Pattern.compile("(?:trace_id|request_id)=([A-Za-z0-9._-]{1,64})");

    // Loki 查询端口：实际负责向 Loki 发 HTTP 请求（实现类是 LokiClient）
    private final LokiQueryPort loki;
    // 读取配置：允许查询的服务、最大时间跨度、最大条数等
    private final LogQueryProperties properties;
    // 时钟：方便测试时固定当前时间
    private final Clock clock;

    // Spring 使用的构造函数；多个构造函数时必须显式标注，否则依赖注入会失败
    @Autowired
    public LogQueryService(LokiQueryPort loki, LogQueryProperties properties) {
        this(loki, properties, Clock.systemUTC());
    }

    // 供单元测试传入固定时钟
    LogQueryService(LokiQueryPort loki, LogQueryProperties properties, Clock clock) {
        this.loki = loki;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 查询日志入口。
     *
     * <p>步骤：1）校验并整理参数 2）拼 LogQL 3）请求 Loki 4）排序并返回分页游标。
     */
    public LogQueryResponse query(
            List<String> services,
            List<String> levels,
            String traceId,
            String keyword,
            String from,
            String to,
            Integer limit,
            String direction) {
        // 1. 校验参数并补上默认值
        LogQuery query = normalize(services, levels, traceId, keyword, from, to, limit, direction);
        // 2. 把查询条件拼成 LogQL，调用 Loki 查询区间日志
        List<LokiQueryPort.LokiEntry> raw = loki.queryRange(
                LogQlBuilder.build(query), query.from(), query.to(), query.limit(), query.backward());
        // 3. 把 Loki 返回的原始记录转换成前端需要的对象（同时解析级别和 trace_id）
        List<LogEntryView> entries = new ArrayList<>();
        for (LokiQueryPort.LokiEntry entry : raw) {
            entries.add(toView(entry));
        }
        // 4. 按时间排序：backward（默认）最新在前，forward 最旧在前
        java.util.Comparator<LogEntryView> comparator = query.backward()
                ? (left, right) -> right.timestamp().compareTo(left.timestamp())
                : (left, right) -> left.timestamp().compareTo(right.timestamp());
        entries.sort(comparator);

        // backward 排序后最后一条最旧；forward 排序后最后一条最新。
        // nextTo 用作“加载更早”或“加载更新”的游标。
        Instant nextTo = entries.isEmpty()
                ? null
                : entries.get(entries.size() - 1).timestamp();
        // 返回条数达到 limit 就认为可能还有更多，hasMore 供前端控制按钮状态
        return new LogQueryResponse(entries, raw.size() >= query.limit(), nextTo);
    }

    /**
     * 校验并整理查询参数，任何非法参数都会抛出 INVALID_ARGUMENT。
     */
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

        // 1. 服务：没传就用默认服务列表，并且必须在配置的白名单内
        List<String> normalizedServices = distinct(services);
        if (normalizedServices.isEmpty()) {
            normalizedServices = properties.defaultServices();
        }
        for (String service : normalizedServices) {
            if (!properties.allowedServices().contains(service)) {
                throw new DomainException(ErrorCode.INVALID_ARGUMENT, "未知服务: " + service);
            }
        }

        // 2. 级别：统一转大写；四个级别全选等价于不按级别过滤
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

        // 3. trace_id：去掉首尾空格，并校验字符集与长度
        String normalizedTrace = traceId == null || traceId.isBlank() ? null : traceId.trim();
        if (normalizedTrace != null && !TRACE_ID.matcher(normalizedTrace).matches()) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "trace_id 格式非法");
        }

        // 4. 关键字：移除控制字符，空字符串视为未填写，最长 200 个字符
        String normalizedKeyword = keyword == null ? null : CONTROL.matcher(keyword.trim()).replaceAll("");
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        if (normalizedKeyword != null && normalizedKeyword.length() > 200) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "keyword 过长");
        }

        // 5. 时间范围：没传 to 就取当前时间，没传 from 就默认查最近 1 小时
        Instant toInstant = to == null || to.isBlank() ? now : parseInstant(to, "to");
        Instant fromInstant = from == null || from.isBlank()
                ? toInstant.minus(Duration.ofHours(1))
                : parseInstant(from, "from");
        if (!fromInstant.isBefore(toInstant)) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "from 必须早于 to");
        }
        // 跨度不能超过配置的最大范围（默认 7 天），避免一次查询扫描过多日志
        if (Duration.between(fromInstant, toInstant).compareTo(properties.maxRange()) > 0) {
            throw new DomainException(
                    ErrorCode.INVALID_ARGUMENT,
                    "时间范围不能超过 " + properties.maxRange().toDays() + " 天");
        }
        // 允许 1 分钟误差，但不能查询未来时间
        if (toInstant.isAfter(now.plus(Duration.ofMinutes(1)))) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "to 不能晚于当前时间");
        }

        // 6. 条数：默认 200，限制在 1 ~ maxLimit（1000）之间
        int effectiveLimit = limit == null
                ? DEFAULT_LIMIT
                : Math.max(1, Math.min(limit, properties.maxLimit()));
        // direction：默认 backward（从新到旧），forward 表示从旧到新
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

    // 解析 ISO 格式时间字符串，例如 2026-12-15T06:00:00Z
    private static Instant parseInstant(String value, String field) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, field + " 时间格式非法");
        }
    }

    // 去空、去重并保持原顺序
    private static List<String> distinct(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return List.copyOf(new LinkedHashSet<>(values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .toList()));
    }

    // 把一条 Loki 日志转换成接口返回对象，并从日志内容中解析级别和 trace_id
    private static LogEntryView toView(LokiQueryPort.LokiEntry entry) {
        // 从日志正文里识别级别（例如 INFO、WARNING、LOG:），再统一成四个标准级别
        String level = null;
        Matcher levelMatcher = LEVEL.matcher(entry.line());
        if (levelMatcher.find()) {
            String rawLevel = levelMatcher.group(1);
            level = LEVEL_ALIASES.getOrDefault(rawLevel, rawLevel);
        }
        // 从日志正文里提取 trace_id / request_id
        String trace = null;
        Matcher traceMatcher = TRACE.matcher(entry.line());
        if (traceMatcher.find()) {
            trace = traceMatcher.group(1);
        }
        return new LogEntryView(
                entry.timestamp(), entry.service(), entry.stream(), level, trace, entry.line());
    }
}
