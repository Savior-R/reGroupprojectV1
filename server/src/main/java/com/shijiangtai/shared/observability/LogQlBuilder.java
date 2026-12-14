package com.shijiangtai.shared.observability;

import java.util.stream.Collectors;

final class LogQlBuilder {

    private LogQlBuilder() {
    }

    static String build(LogQuery query) {
        String services = query.services().stream()
                .map(service -> service.replaceAll("[^a-z0-9-]", ""))
                .collect(Collectors.joining("|"));
        StringBuilder logql = new StringBuilder("{service=~\"^(").append(services).append(")$\"}");
        if (query.traceId() != null) {
            logql.append(" |~ \"(trace_id|request_id)=")
                    .append(regexEscape(query.traceId()))
                    .append("\"");
        }
        if (query.keyword() != null) {
            logql.append(" |= \"").append(lineEscape(query.keyword())).append("\"");
        }
        if (!query.levels().isEmpty()) {
            logql.append(" |~ \"\\\\s(")
                    .append(String.join("|", query.levels()))
                    .append(")\\\\s\"");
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
