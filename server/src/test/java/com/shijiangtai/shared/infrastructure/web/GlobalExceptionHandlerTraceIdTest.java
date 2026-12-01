package com.shijiangtai.shared.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

class GlobalExceptionHandlerTraceIdTest {

    @Test
    void errorBodyUsesTraceIdEstablishedByFilter() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(TraceIdFilter.REQUEST_ATTRIBUTE, "trace-from-filter");

        ResponseEntity<ApiErrorResponse> response =
                new GlobalExceptionHandler().handleUnknown(new RuntimeException("boom"), request);

        ApiErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.traceId()).isEqualTo("trace-from-filter");
    }
}
