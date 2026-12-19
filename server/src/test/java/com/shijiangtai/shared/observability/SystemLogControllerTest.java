package com.shijiangtai.shared.observability;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.shijiangtai.shared.infrastructure.web.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class SystemLogControllerTest {

    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new SystemLogController(mock(LogQueryService.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void nonNumericLimitReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/api/v1/system/logs").param("limit", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
    }
}
