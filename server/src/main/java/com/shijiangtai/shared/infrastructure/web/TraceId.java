package com.shijiangtai.shared.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * trace_id 读取工具（02 §8.1、15 §2.11）。
 *
 * <p>异常处理器、审计日志等需要回填 {@code trace_id} 时统一走这里，
 * 保证响应体、响应头、应用日志使用同一个值：
 * <ol>
 *   <li>{@link TraceIdFilter} 写入的请求属性；</li>
 *   <li>MDC（异步线程 / 非 Web 入口）；</li>
 *   <li>合法的请求头；</li>
 *   <li>兜底生成 UUID（例如过滤器未覆盖的测试直接调用 advice）。</li>
 * </ol>
 */
public final class TraceId {

    private TraceId() {
    }

    public static String current() {
        return MDC.get(TraceIdFilter.MDC_KEY);
    }

    public static String resolve(HttpServletRequest request) {
        Object attribute = request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE);
        if (attribute instanceof String value && !value.isBlank()) {
            return value;
        }
        String current = current();
        if (current != null && !current.isBlank()) {
            return current;
        }
        String header = request.getHeader(TraceIdFilter.HEADER_NAME);
        if (TraceIdFilter.isValid(header)) {
            return header;
        }
        return UUID.randomUUID().toString();
    }
}
