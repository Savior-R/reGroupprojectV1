package com.shijiangtai.shared.infrastructure.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * trace_id 入口与 HTTP 访问日志（00 §7、15 §2.11）。
 *
 * <p>优先级最高，保证 Spring Security / MVC 之前就建立关联 ID：
 * <ul>
 *   <li>请求头 {@code X-Trace-Id} 合法（1—64 位字母 / 数字 / {@code ._-}）时沿用，
 *       便于前端、Nginx、Java 串起同一条链路；缺失或非法时生成 UUID，防止日志注入。</li>
 *   <li>写入 SLF4J MDC（key {@code trace_id}），日志 pattern 统一输出。</li>
 *   <li>写回响应头 {@code X-Trace-Id}，前端与网关可据此定位问题。</li>
 *   <li>请求结束输出 method / path / status / duration_ms；不记录 query，
 *       避免 token 等敏感参数进入日志。</li>
 * </ul>
 *
 * <p>健康检查不记录访问日志，避免探针刷屏；其余请求即使异常也由 finally 清理 MDC，
 * 防止线程复用造成 trace_id 串号。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-Trace-Id";
    static final String MDC_KEY = "trace_id";
    static final String REQUEST_ATTRIBUTE = TraceIdFilter.class.getName() + ".traceId";

    private static final Pattern VALID_TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Logger log = LoggerFactory.getLogger(TraceIdFilter.class);

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator/health");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String traceId = resolveTraceId(request.getHeader(HEADER_NAME));
        request.setAttribute(REQUEST_ATTRIBUTE, traceId);
        response.setHeader(HEADER_NAME, traceId);
        MDC.put(MDC_KEY, traceId);
        long startedAt = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;
            logAccess(request, response, durationMs);
            MDC.remove(MDC_KEY);
        }
    }

    static String resolveTraceId(String candidate) {
        return isValid(candidate) ? candidate : UUID.randomUUID().toString();
    }

    static boolean isValid(String candidate) {
        return candidate != null && VALID_TRACE_ID.matcher(candidate).matches();
    }

    private static void logAccess(
            HttpServletRequest request, HttpServletResponse response, long durationMs) {
        int status = response.getStatus();
        if (status >= 500) {
            log.warn(
                    "http_request method={} path={} status={} duration_ms={}",
                    request.getMethod(), request.getRequestURI(), status, durationMs);
            return;
        }
        log.info(
                "http_request method={} path={} status={} duration_ms={}",
                request.getMethod(), request.getRequestURI(), status, durationMs);
    }
}
