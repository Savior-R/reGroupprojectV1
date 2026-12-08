package com.shijiangtai.shared.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void reusesValidIncomingTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/courses");
        request.addHeader(TraceIdFilter.HEADER_NAME, "trace-abc.123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
            assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isEqualTo("trace-abc.123");
            assertThat(servletRequest.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE))
                    .isEqualTo("trace-abc.123");
        });

        assertThat(response.getHeader(TraceIdFilter.HEADER_NAME)).isEqualTo("trace-abc.123");
        assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void generatesTraceIdWhenHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/courses");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
        });

        String traceId = request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE).toString();
        assertThat(traceId).isNotBlank();
        assertThat(UUID.fromString(traceId)).isNotNull();
        assertThat(response.getHeader(TraceIdFilter.HEADER_NAME)).isEqualTo(traceId);
        assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void rejectsTraceIdWithUnsafeCharacters() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/courses");
        request.addHeader(TraceIdFilter.HEADER_NAME, "bad trace id!");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
        });

        String traceId = response.getHeader(TraceIdFilter.HEADER_NAME);
        assertThat(traceId).isNotBlank().isNotEqualTo("bad trace id!");
        assertThat(TraceIdFilter.isValid(traceId)).isTrue();
    }

    @Test
    void skipsHealthProbe() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (servletRequest, servletResponse) -> {
        });

        assertThat(response.getHeader(TraceIdFilter.HEADER_NAME)).isNull();
        assertThat(request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE)).isNull();
        assertThat(MDC.get(TraceIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void resolvePrefersFilterAttributeOverHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceIdFilter.HEADER_NAME, "header-trace");
        request.setAttribute(TraceIdFilter.REQUEST_ATTRIBUTE, "attribute-trace");

        assertThat(TraceId.resolve(request)).isEqualTo("attribute-trace");
    }

    @Test
    void resolveFallsBackToHeaderWhenFilterAttributeIsMissing() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(TraceIdFilter.HEADER_NAME, "header-trace");

        assertThat(TraceId.resolve(request)).isEqualTo("header-trace");
    }

    @Test
    void resolveGeneratesTraceIdWhenNothingIsAvailable() {
        String traceId = TraceId.resolve(new MockHttpServletRequest());

        assertThat(UUID.fromString(traceId)).isNotNull();
    }
}
