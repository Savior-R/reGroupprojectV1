package com.shijiangtai.shared.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.shared.infrastructure.security.HeaderIdentity;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;

class IdempotencyFilterTest {

    private final IdempotencyStore store = mock(IdempotencyStore.class);
    private final IdempotencyFilter filter = new IdempotencyFilter(store, new ObjectMapper());

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void replaysCachedResponseWithoutInvokingChain() throws Exception {
        MockHttpServletRequest request = post("/api/v1/courses", "{\"name\":\"课程\"}", "key-1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(store.start(
                eq("anonymous"), eq("key-1"), eq("POST"), eq("/api/v1/courses"),
                anyString(), any(Instant.class)))
                .thenReturn(IdempotencyStore.StartResult.replay(
                        new IdempotencyStore.StoredResponse(
                                201, "application/json", "{\"id\":\"course-1\"}")));
        int[] calls = {0};
        FilterChain chain = (req, res) -> calls[0]++;

        filter.doFilter(request, response, chain);

        assertThat(calls[0]).isZero();
        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentType()).isEqualTo("application/json");
        assertThat(response.getHeader(IdempotencyFilter.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo("{\"id\":\"course-1\"}");
    }

    @Test
    void executesChainThenCachesSuccessfulResponseAndPassesRequestBody() throws Exception {
        MockHttpServletRequest request = post("/api/v1/courses", "{\"name\":\"课程\"}", "key-2");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(store.start(
                eq("anonymous"), eq("key-2"), eq("POST"), eq("/api/v1/courses"),
                anyString(), any(Instant.class)))
                .thenReturn(IdempotencyStore.StartResult.started());
        String[] seenBody = {null};
        FilterChain chain = (req, res) -> {
            seenBody[0] = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            HttpServletResponse httpResponse = (HttpServletResponse) res;
            httpResponse.setStatus(201);
            httpResponse.setContentType("application/json");
            httpResponse.getWriter().write("{\"id\":\"course-2\"}");
        };

        filter.doFilter(request, response, chain);

        assertThat(seenBody[0]).isEqualTo("{\"name\":\"课程\"}");
        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo("{\"id\":\"course-2\"}");
        verify(store).complete(
                eq("anonymous"), eq("key-2"), eq(201), any(), eq("{\"id\":\"course-2\"}"),
                any(Instant.class));
        verify(store, never()).release(anyString(), anyString());
    }

    @Test
    void returns409ForConflictWithoutInvokingChain() throws Exception {
        MockHttpServletRequest request = post("/api/v1/courses", "{\"name\":\"课程\"}", "key-3");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(store.start(
                eq("anonymous"), eq("key-3"), eq("POST"), eq("/api/v1/courses"),
                anyString(), any(Instant.class)))
                .thenReturn(IdempotencyStore.StartResult.conflict("Idempotency-Key 已用于其他请求"));
        int[] calls = {0};
        FilterChain chain = (req, res) -> calls[0]++;

        filter.doFilter(request, response, chain);

        assertThat(calls[0]).isZero();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("\"code\":\"IDEMPOTENCY_CONFLICT\"")
                .contains("\"trace_id\":");
    }

    @Test
    void releasesReservationForNon2xxResponse() throws Exception {
        MockHttpServletRequest request = post("/api/v1/courses", "{}", "key-4");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(store.start(anyString(), eq("key-4"), anyString(), anyString(), anyString(), any()))
                .thenReturn(IdempotencyStore.StartResult.started());
        FilterChain chain = (req, res) -> {
            HttpServletResponse httpResponse = (HttpServletResponse) res;
            httpResponse.setStatus(400);
            httpResponse.setContentType("application/json");
            httpResponse.getWriter().write("{\"code\":\"VALIDATION_ERROR\"}");
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo("{\"code\":\"VALIDATION_ERROR\"}");
        verify(store).release("anonymous", "key-4");
        verify(store, never()).complete(anyString(), anyString(), anyInt(),
                any(), anyString(), any());
    }

    @Test
    void releasesReservationWhenChainThrows() {
        MockHttpServletRequest request = post("/api/v1/courses", "{}", "key-5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(store.start(anyString(), eq("key-5"), anyString(), anyString(), anyString(), any()))
                .thenReturn(IdempotencyStore.StartResult.started());

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            throw new ServletException("boom");
        })).isInstanceOf(ServletException.class);

        verify(store).release("anonymous", "key-5");
    }

    @Test
    void rejectsInvalidIdempotencyKey() throws Exception {
        MockHttpServletRequest request = post("/api/v1/courses", "{}", "bad key!");
        MockHttpServletResponse response = new MockHttpServletResponse();
        int[] calls = {0};

        filter.doFilter(request, response, (req, res) -> calls[0]++);

        assertThat(calls[0]).isZero();
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("\"code\":\"VALIDATION_ERROR\"")
                .contains("Idempotency-Key");
        verifyNoInteractions(store);
    }

    @Test
    void skipsGetRequestsWithoutHeaderAndMultipart() throws Exception {
        int[] calls = {0};
        FilterChain chain = (req, res) -> calls[0]++;

        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/v1/courses");
        get.addHeader(IdempotencyFilter.HEADER_NAME, "key-get");
        filter.doFilter(get, new MockHttpServletResponse(), chain);

        MockHttpServletRequest noHeader =
                new MockHttpServletRequest("POST", "/api/v1/courses");
        noHeader.setContentType("application/json");
        filter.doFilter(noHeader, new MockHttpServletResponse(), chain);

        MockHttpServletRequest multipart =
                new MockHttpServletRequest("POST", "/api/v1/admin/majors/import");
        multipart.setContentType("multipart/form-data; boundary=x");
        multipart.addHeader(IdempotencyFilter.HEADER_NAME, "key-upload");
        filter.doFilter(multipart, new MockHttpServletResponse(), chain);

        MockHttpServletRequest nonApi = new MockHttpServletRequest("POST", "/internal/search/reindex");
        nonApi.addHeader(IdempotencyFilter.HEADER_NAME, "key-internal");
        filter.doFilter(nonApi, new MockHttpServletResponse(), chain);

        assertThat(calls[0]).isEqualTo(4);
        verifyNoInteractions(store);
    }

    @Test
    void scopeUsesJwtSubjectOrHeaderIdentity() {
        MockHttpServletRequest request = post("/api/v1/courses", "{}", "key-scope");
        UUID accountId = UUID.fromString("00000000-0000-0000-0000-000000000010");
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .claim("sub", accountId.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(jwt, null, List.of()));
        assertThat(IdempotencyFilter.currentScope()).isEqualTo("account:" + accountId);

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new HeaderIdentity(accountId, "TEACHER", null), null, List.of()));
        assertThat(IdempotencyFilter.currentScope()).isEqualTo("account:" + accountId);

        SecurityContextHolder.clearContext();
        assertThat(IdempotencyFilter.currentScope()).isEqualTo("anonymous");
        assertThat(request.getMethod()).isEqualTo("POST");
    }

    @Test
    void fingerprintIgnoresQueryOrderAndChangesWithBody() {
        String a = IdempotencyFilter.fingerprint(
                "POST", "/api/v1/courses", "b=2&a=1", "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8));
        String b = IdempotencyFilter.fingerprint(
                "POST", "/api/v1/courses", "a=1&b=2", "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8));
        String c = IdempotencyFilter.fingerprint(
                "POST", "/api/v1/courses", "a=1&b=2", "{\"name\":\"y\"}".getBytes(StandardCharsets.UTF_8));
        String d = IdempotencyFilter.fingerprint(
                "PUT", "/api/v1/courses", "a=1&b=2", "{\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8));

        assertThat(a).isEqualTo(b).hasSize(64);
        assertThat(c).isNotEqualTo(b);
        assertThat(d).isNotEqualTo(b);
        assertThat(IdempotencyFilter.canonicalQuery(null)).isEmpty();
        assertThat(IdempotencyFilter.canonicalQuery("b=2&a=1")).isEqualTo("a=1&b=2");
    }

    private static MockHttpServletRequest post(String path, String body, String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        request.addHeader(IdempotencyFilter.HEADER_NAME, key);
        return request;
    }
}
