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
 * <p>用大白话讲：这个过滤器就是给「每一次 HTTP 请求」发一个「快递单号」。
 * 前端、Nginx、Java、Python 都认这个单号（放在请求头 {@code X-Trace-Id} 里），
 * 每打一行日志都把这个单号写进去。排查问题时，拿着单号去日志中心一搜，
 * 就能把这次请求经过的所有服务、所有日志串成一条线。</p>
 *
 * <p>它一共干四件事：</p>
 * <ul>
 *   <li><b>拿单号</b>：请求头 {@code X-Trace-Id} 合法（1—64 位字母 / 数字 / {@code ._-}）时沿用，
 *       这样前端、Nginx、Java 用的是同一个单号；没带或者格式不对就自己生成一个 UUID。
 *       为什么要限制格式？防止有人故意在请求头里塞换行、乱码之类的东西伪造日志（日志注入）。</li>
 *   <li><b>存单号</b>：写入 SLF4J 的 MDC（key 是 {@code trace_id}）。MDC 可以理解为
 *       「当前线程的小抽屉」，日志 pattern 里写 {@code %X{trace_id}} 就会自动从这个抽屉取值，
 *       不用每个地方都手动把 traceId 作为参数传进 log.info(...)。</li>
 *   <li><b>回单号</b>：写回响应头 {@code X-Trace-Id}，前端出问题时可以拿这个值来找后端日志；
 *       异常响应体里的 trace_id 也是同一个值。</li>
 *   <li><b>记访问日志</b>：请求结束时输出 method / path / status / duration_ms；
 *       只记路径 {@code requestURI}，不记录 query（查询参数），避免 token、验证码等敏感信息进日志。</li>
 * </ul>
 *
 * <p>另外两点：</p>
 * <ul>
 *   <li>健康检查（{@code /actuator/health}）直接跳过，不然监控探针每隔几秒刷一条日志，把日志刷爆。</li>
 *   <li>不管请求正常还是抛异常，最后都会在 {@code finally} 里清空 MDC。
 *       Tomcat 的线程是复用的，如果不清，下一个请求可能「捡到」上一个请求的单号，
 *       日志就对不上了（这叫串号）。</li>
 * </ul>
 *
 * <p>为什么排在最前面？{@link Ordered#HIGHEST_PRECEDENCE} 让它比 Spring Security、MVC 都先执行，
 * 这样连权限校验失败、参数解析失败这些早期日志也能带上正确的 trace_id。</p>
 */
@Component
// 注册成 Spring Bean，交给容器管理。
// @Order(HIGHEST_PRECEDENCE)：在所有过滤器里排最前面执行。
// 原因：后面的权限校验（Spring Security）、参数校验、Controller 报错时也要打日志，
// 得先让它们用上 trace_id，所以这个过滤器必须第一个跑。
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {
    // extends OncePerRequestFilter：Spring 提供的「一次请求只走一遍」的过滤器基类，
    // 即使请求内部发生了 forward / include 转发，也不会重复执行，避免同一个请求生成两个单号。

    /** 请求头 / 响应头里用的名字，前端、Nginx、Java 约定都用这个。 */
    public static final String HEADER_NAME = "X-Trace-Id";

    /** 放进 MDC 的 key，和 application.yml 里日志 pattern 的 %X{trace_id} 对应。 */
    static final String MDC_KEY = "trace_id";

    /**
     * 把 trace_id 挂到 request 对象上的属性名。
     * 目的：请求处理过程中（比如异常处理器）想拿 trace_id 时，可以直接从 request 属性里取，
     * 不用依赖 MDC（有些场景 MDC 可能已经被清理了）。
     */
    static final String REQUEST_ATTRIBUTE = TraceIdFilter.class.getName() + ".traceId";

    /**
     * 合法的 trace_id 长什么样：1 到 64 位，只能是英文字母、数字、点、下划线、短横线。
     * 这个正则是在拦住「乱七八糟的内容」：如果有人把换行符、空格、大括号塞进请求头，
     * 日志格式会被破坏，甚至伪造出假的日志行，所以不合规的一律不认，改用自己生成的 UUID。
     */
    private static final Pattern VALID_TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /** 本类自己的日志记录器，用来输出访问日志。 */
    private static final Logger log = LoggerFactory.getLogger(TraceIdFilter.class);

    /**
     * 哪些请求不用走这个过滤器。
     * 健康检查接口 /actuator/health 每隔几秒就会被 Docker / 负载均衡探测一次，
     * 如果也记访问日志会刷屏，所以直接跳过：不分配 trace_id、不记访问日志。
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 把所有以 /actuator/health 开头的路径都排除掉
        return request.getRequestURI().startsWith("/actuator/health");
    }

    /**
     * 过滤器的主逻辑：请求进来时发单号、存单号；请求结束时记访问日志、清单号。
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        // 1. 拿单号：看看请求头里有没有带 X-Trace-Id，合法就用现成的，不合法或没带就新生成一个。
        String traceId = resolveTraceId(request.getHeader(HEADER_NAME));

        // 2. 把单号挂到 request 属性上，方便后面的异常处理器等地方直接读取。
        request.setAttribute(REQUEST_ATTRIBUTE, traceId);

        // 3. 把单号写回响应头：前端 / Nginx 拿到响应后可以知道这次请求对应的单号，便于排查。
        response.setHeader(HEADER_NAME, traceId);

        // 4. 把单号放进当前线程的 MDC 小抽屉，后面所有日志的 %X{trace_id} 都会自动带上它。
        MDC.put(MDC_KEY, traceId);

        // 5. 记下开始时间（纳秒，最精确），等请求处理完用来算耗时。
        long startedAt = System.nanoTime();
        try {
            // 交给后面的过滤器 / Controller 继续处理这次请求。
            filterChain.doFilter(request, response);
        } finally {
            // finally 保证：不管业务代码正常返回还是抛异常，下面两步一定会执行。

            // 6. 算耗时：纳秒差除以 100 万得到毫秒数。
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;

            // 7. 打一条访问日志：请求方法、路径、状态码、耗时。必须在清 MDC 之前打，这样才能带上 trace_id。
            logAccess(request, response, durationMs);

            // 8. 清空 MDC，防止线程被下一个请求复用时「串号」。
            MDC.remove(MDC_KEY);
        }
    }

    /**
     * 决定这次请求用哪个 trace_id。
     * 请求头里的值合法就沿用（这样能和前端、Nginx 对上），否则生成一个新的 UUID。
     */
    static String resolveTraceId(String candidate) {
        return isValid(candidate) ? candidate : UUID.randomUUID().toString();
    }

    /**
     * 校验 trace_id 是否合法：不能为空，且必须完全匹配「1—64 位字母数字._-」的规则。
     * 用 matches 要求整串都匹配，而不是只包含一部分。
     */
    static boolean isValid(String candidate) {
        return candidate != null && VALID_TRACE_ID.matcher(candidate).matches();
    }

    /**
     * 输出访问日志。
     * 只记录请求方法、路径（不含查询参数）、状态码和耗时。
     * 状态码 500 及以上（服务端出错）用 WARN 级别，方便在日志中心按「警告 / 错误」筛出来；
     * 其余 2xx / 3xx / 4xx 用 INFO 级别。
     */
    private static void logAccess(
            HttpServletRequest request, HttpServletResponse response, long durationMs) {
        // 当前响应的 HTTP 状态码，比如 200、404、500
        int status = response.getStatus();
        if (status >= 500) {
            // 5xx 属于服务端异常，提升为 WARN 级别，排查时更容易看到
            log.warn(
                    "http_request method={} path={} status={} duration_ms={}",
                    request.getMethod(), request.getRequestURI(), status, durationMs);
            return;
        }
        // 非 5xx（正常请求、重定向、客户端错误）用 INFO 级别
        log.info(
                "http_request method={} path={} status={} duration_ms={}",
                request.getMethod(), request.getRequestURI(), status, durationMs);
    }
}
