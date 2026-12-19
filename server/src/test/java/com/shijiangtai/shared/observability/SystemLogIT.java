package com.shijiangtai.shared.observability;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.shijiangtai.m3classroom.persistence.PostgresIntegrationTest;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** 日志中心（20 §2、16 §11）：仅系统管理员可查询 /api/v1/system/logs。 */
@AutoConfigureMockMvc
class SystemLogIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LokiQueryPort loki;

    @Test
    void systemAdminCanQueryLogsWithSnakeCaseFields() throws Exception {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(
                        Instant.parse("2026-12-14T09:59:00Z"), "app", "stdout",
                        "2026-12-14 09:59:00.000 INFO [t] [trace_id=older] http_request status=200"),
                new LokiQueryPort.LokiEntry(
                        Instant.parse("2026-12-14T10:00:00Z"), "app", "stdout",
                        "2026-12-14 10:00:00.000 INFO [t] [trace_id=abc123] http_request status=200")));
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].service").value("app"))
                .andExpect(jsonPath("$.entries[0].level").value("INFO"))
                .andExpect(jsonPath("$.entries[0].trace_id").value("abc123"))
                .andExpect(jsonPath("$.entries[0].timestamp").value("2026-12-14T10:00:00Z"))
                .andExpect(jsonPath("$.next_to").value("2026-12-14T09:59:00Z"))
                .andExpect(jsonPath("$.has_more").value(false));
    }

    @Test
    void schoolAdminTeacherAndStudentAreForbidden() throws Exception {
        String admin = register("admin");
        String teacher = register("teacher");
        String student = register("student");

        for (String token : List.of(admin, teacher, student)) {
            mockMvc.perform(get("/api/v1/system/logs").header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void oldAdminLogsPathIsForbidden() throws Exception {
        String token = loginSysadmin();
        String admin = register("admin");

        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + admin))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/system/logs")).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidServiceReturnsBadRequest() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/logs")
                        .param("service", "evil")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
    }

    @Test
    void lokiFailureMapsToServiceUnavailable() throws Exception {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean()))
                .thenThrow(new DomainException(ErrorCode.LOG_STORE_UNAVAILABLE, "日志服务暂不可用"));
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("LOG_STORE_UNAVAILABLE"));
    }

    @Test
    void badLokiResponseMapsToBadGateway() throws Exception {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean()))
                .thenThrow(new DomainException(ErrorCode.LOG_STORE_BAD_RESPONSE, "日志服务返回异常"));
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("LOG_STORE_BAD_RESPONSE"));
    }

    private String loginSysadmin() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"sysadmin","password":"Demo1234!"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }

    private String register(String type) throws Exception {
        String username = "日志" + type + UUID.randomUUID().toString().substring(0, 6);
        String body = switch (type) {
            case "student" -> """
                    {"account_type":"student","username":"%s","password":"%s",
                     "school_id":"00000000-0000-0000-0000-000000000001",
                     "class_id":"00000000-0000-0000-0000-000000000200"}
                    """.formatted(username, PASSWORD);
            case "teacher" -> """
                    {"account_type":"teacher","username":"%s","password":"%s",
                     "school_id":"00000000-0000-0000-0000-000000000001",
                     "major_ids":["00000000-0000-0000-0000-000000000300"]}
                    """.formatted(username, PASSWORD);
            default -> """
                    {"account_type":"admin","username":"%s","password":"%s"}
                    """.formatted(username, PASSWORD);
        };
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }
}
