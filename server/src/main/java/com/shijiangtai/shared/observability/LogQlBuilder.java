package com.shijiangtai.shared.observability;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 负责把前端传来的查询条件拼接成 Loki 使用的 LogQL 语句。
 *
 * <p>生成示例：{@code {service=~"^(app|ai)$"} |= "登录失败" |~ "(?:^|\\s)(ERROR)(?:\\s|:)"}。
 */
final class LogQlBuilder {

    // 每个标准级别对应一组日志写法：
    // DEBUG 兼容 Java 的 TRACE，INFO 兼容 PostgreSQL 的 LOG，
    // WARN 兼容 Python 的 WARNING，ERROR 兼容 CRITICAL / FATAL / PANIC。
    private static final Map<String, List<String>> LEVEL_PATTERNS = Map.of(
            "DEBUG", List.of("DEBUG", "TRACE"),
            "INFO", List.of("INFO", "LOG"),
            "WARN", List.of("WARN", "WARNING"),
            "ERROR", List.of("ERROR", "CRITICAL", "FATAL", "PANIC"));

    private LogQlBuilder() {
    }

    /**
     * 根据查询条件拼接 LogQL。
     *
     * <p>拼接顺序：服务标签 → trace_id → 关键字 → 级别，条件之间使用 Loki 的管道符 | 连接。
     */
    static String build(LogQuery query) {
        // 1. 服务条件：只保留小写字母、数字和短横线，拼成 {service=~"^(app|ai)$"}
        //    LogQL 的 =~ 表示正则匹配，^ 和 $ 保证完全匹配服务名。
        String services = query.services().stream()
                .map(service -> service.replaceAll("[^a-z0-9-]", ""))
                .collect(Collectors.joining("|"));
        StringBuilder logql = new StringBuilder("{service=~\"^(").append(services).append(")$\"}");

        // 2. trace_id 条件：|~ 表示按正则过滤，匹配 trace_id=xxx 或 request_id=xxx
        if (query.traceId() != null) {
            logql.append(" |~ \"(trace_id|request_id)=")
                    .append(regexEscape(query.traceId()))
                    .append("\"");
        }

        // 3. 关键字条件：|= 表示日志行中必须包含这段文字（字面量匹配，不是正则）
        if (query.keyword() != null) {
            logql.append(" |= \"")
                    .append(lineEscape(query.keyword()))
                    .append("\"");
        }

        // 4. 级别条件：把选中的标准级别展开成多种日志写法，再用正则匹配行首或空白后的级别。
        //    例如 WARN 会展开为 WARN|WARNING，兼容 Java 和 Python 的日志格式。
        if (!query.levels().isEmpty()) {
            String alternation = query.levels().stream()
                    .flatMap(level -> LEVEL_PATTERNS.getOrDefault(level, List.of(level)).stream())
                    .collect(Collectors.joining("|"));
            logql.append(" |~ \"(?:^|\\\\s)(")
                    .append(alternation)
                    .append(")(?:\\\\s|:)\"");
        }
        return logql.toString();
    }

    /** trace_id 已限制字符集；转义 RE2 中有含义的 \ 与 .。 */
    private static String regexEscape(String value) {
        return value.replace("\\", "\\\\").replace(".", "\\.");
    }

    /** LogQL 行过滤是带引号的字面量：先转义反斜杠，再转义引号。 */
    private static String lineEscape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
