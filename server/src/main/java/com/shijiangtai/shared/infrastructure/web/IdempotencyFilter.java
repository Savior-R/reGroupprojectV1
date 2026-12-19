package com.shijiangtai.shared.infrastructure.web;

import com.shijiangtai.shared.domain.ErrorCode;
import com.shijiangtai.shared.infrastructure.security.HeaderIdentity;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.ObjectMapper;

/**
 * REST API 幂等中间件（02 §8.4）。
 *
 * <p>仅处理带 {@code Idempotency-Key} 的 {@code /api/v1/**} 写请求
 * （POST / PUT / PATCH / DELETE，multipart 上传除外）：
 * <ul>
 *   <li>key 在账号（未登录为匿名）范围内唯一；同一 key + 相同请求指纹（方法、路径、排序后的
 *       query、请求体 SHA-256）在 24 小时内重放首次 2xx 响应，并带
 *       {@code Idempotency-Replayed: true}；</li>
 *   <li>同一 key 但请求指纹不同、或首次请求仍在处理中，返回 409
 *       {@link ErrorCode#IDEMPOTENCY_CONFLICT}；</li>
 *   <li>非 2xx 响应不缓存并释放预留，允许客户端修正或重试；</li>
 *   <li>没有 {@code Idempotency-Key} 的请求保持原行为。</li>
 * </ul>
 *
 * <p>顺序在 Spring Security 之后（{@code @Order(10)}）：只对已通过认证 / 授权的请求生效，
 * 并可从 {@link SecurityContextHolder} 取账号作为 scope。multipart 请求不缓存请求体，
 * 直接放行。
 */
@Component
@Order(10)
public class IdempotencyFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotency-Replayed";

    private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final String API_PREFIX = "/api/v1/";
    private static final String JSON_UTF8 = "application/json;charset=UTF-8";

    private final IdempotencyStore store;
    private final ObjectMapper objectMapper;

    public IdempotencyFilter(IdempotencyStore store, ObjectMapper objectMapper) {
        this.store = Objects.requireNonNull(store, "store");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!MUTATING_METHODS.contains(request.getMethod().toUpperCase(Locale.ROOT))) {
            return true;
        }
        String path = path(request);
        if (!path.startsWith(API_PREFIX)) {
            return true;
        }
        if (request.getHeader(HEADER_NAME) == null) {
            return true;
        }
        String contentType = request.getContentType();
        return contentType != null
                && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String key = request.getHeader(HEADER_NAME).trim();
        if (key.isEmpty() || !KEY_PATTERN.matcher(key).matches()) {
            writeError(request, response, ErrorCode.VALIDATION_ERROR,
                    "Idempotency-Key 格式非法", Map.of("field", HEADER_NAME));
            return;
        }

        byte[] requestBody = request.getInputStream().readAllBytes();
        HttpServletRequest wrappedRequest = new CachedBodyRequest(request, requestBody);
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        String path = path(request);
        String fingerprint = fingerprint(
                method, path, canonicalQuery(request.getQueryString()), requestBody);
        String scope = currentScope();

        IdempotencyStore.StartResult start;
        try {
            start = store.start(scope, key, method, path, fingerprint, Instant.now());
        } catch (DataAccessException exception) {
            log.error("Idempotency store unavailable", exception);
            writeError(request, response, ErrorCode.SERVICE_UNAVAILABLE,
                    "幂等服务暂不可用", Map.of());
            return;
        }
        switch (start.outcome()) {
            case REPLAY -> {
                writeReplay(response, start.response());
                return;
            }
            case CONFLICT -> {
                writeError(request, response, ErrorCode.IDEMPOTENCY_CONFLICT,
                        start.message() == null ? "幂等键冲突" : start.message(),
                        Map.of());
                return;
            }
            case STARTED -> {
                // fall through to execute
            }
        }

        ContentCachingResponseWrapper responseWrapper =
                new ContentCachingResponseWrapper(response);
        boolean chainCompleted = false;
        try {
            filterChain.doFilter(wrappedRequest, responseWrapper);
            chainCompleted = true;
            int status = responseWrapper.getStatus();
            if (status >= 200 && status < 300) {
                byte[] body = responseWrapper.getContentAsByteArray();
                try {
                    store.complete(
                            scope,
                            key,
                            status,
                            responseWrapper.getContentType(),
                            new String(body, StandardCharsets.UTF_8),
                            Instant.now());
                } catch (RuntimeException exception) {
                    log.warn("Failed to persist idempotent response: method={} path={}",
                            method, path, exception);
                }
            } else {
                releaseQuietly(scope, key);
            }
        } catch (ServletException | IOException | RuntimeException | Error exception) {
            releaseQuietly(scope, key);
            throw exception;
        } finally {
            if (chainCompleted) {
                responseWrapper.copyBodyToResponse();
            }
        }
    }

    private void releaseQuietly(String scope, String key) {
        try {
            store.release(scope, key);
        } catch (RuntimeException exception) {
            log.warn("Failed to release idempotency reservation: scope={}", scope, exception);
        }
    }

    private void writeReplay(
            HttpServletResponse response, IdempotencyStore.StoredResponse stored)
            throws IOException {
        response.setStatus(stored.status());
        if (stored.contentType() != null && !stored.contentType().isBlank()) {
            response.setContentType(stored.contentType());
        }
        response.setHeader(REPLAYED_HEADER, "true");
        byte[] body = stored.body() == null
                ? new byte[0]
                : stored.body().getBytes(StandardCharsets.UTF_8);
        if (body.length > 0) {
            response.getOutputStream().write(body);
        }
        response.flushBuffer();
    }

    private void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            ErrorCode code,
            String message,
            Map<String, Object> details)
            throws IOException {
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(JSON_UTF8);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code.name());
        body.put("message", message);
        body.put("details", details);
        body.put("trace_id", TraceId.resolve(request));
        byte[] bytes = objectMapper.writeValueAsString(body)
                .getBytes(StandardCharsets.UTF_8);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
        response.flushBuffer();
    }

    static String currentScope() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return "anonymous";
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof Jwt jwt) {
            String subject = jwt.getSubject();
            if (subject != null && !subject.isBlank()) {
                return "account:" + subject;
            }
        } else if (principal instanceof HeaderIdentity identity) {
            return "account:" + identity.accountId();
        }
        String name = authentication.getName();
        if (name != null && !name.isBlank() && !"anonymousUser".equals(name)) {
            return "account:" + name;
        }
        return "anonymous";
    }

    static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri;
    }

    static String canonicalQuery(String query) {
        if (query == null || query.isBlank()) {
            return "";
        }
        String[] parts = query.split("&");
        List<String> sorted = new ArrayList<>(Arrays.asList(parts));
        sorted.removeIf(part -> part.isEmpty());
        sorted.sort(String::compareTo);
        return String.join("&", sorted);
    }

    static String fingerprint(String method, String path, String query, byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(method.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update(canonicalQuery(query).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update(body);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream delegate = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return delegate.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException("async read not supported");
                }

                @Override
                public int read() {
                    return delegate.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return delegate.read(buffer, offset, length);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            Charset charset = getCharacterEncoding() == null
                    ? StandardCharsets.UTF_8
                    : Charset.forName(getCharacterEncoding());
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }
}
