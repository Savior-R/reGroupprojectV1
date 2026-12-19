package com.shijiangtai.m1auth.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.shijiangtai.m3classroom.persistence.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 系统管理员只读审计查看（{@code GET /api/v1/system/audit}，16 §12、20 §3.3）。
 *
 * <p>覆盖：登录审计 / 课程审计 / 课堂事件只读查询、权限隔离、参数校验、
 * 以及不写业务表（只执行 SELECT）。
 */
@AutoConfigureMockMvc
class SystemAuditIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";
    private static final UUID COURSE_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000100");
    private static final UUID TEACHER_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000010");
    private static final UUID STUDENT_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final UUID COURSE_AUDIT_ID =
            UUID.fromString("92000000-0000-0000-0000-000000000001");
    private static final UUID SESSION_ID =
            UUID.fromString("93000000-0000-0000-0000-000000000001");
    private static final UUID EVENT_ID =
            UUID.fromString("94000000-0000-0000-0000-000000000001");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/system/audit").param("category", "login"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void schoolAdminTeacherStudentCannotReadAudit() throws Exception {
        for (String type : new String[] {"admin", "teacher", "student"}) {
            String token = register(type);
            mockMvc.perform(get("/api/v1/system/audit")
                            .param("category", "login")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void systemAdminCanReadLoginAudit() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/audit")
                        .param("category", "login")
                        .param("keyword", "sysadmin")
                        .param("limit", "5")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated_at", notNullValue()))
                .andExpect(jsonPath("$.category").value("login"))
                .andExpect(jsonPath("$.limit").value(5))
                .andExpect(jsonPath("$.entries").isArray())
                .andExpect(jsonPath("$.entries[0].category").value("login"))
                .andExpect(jsonPath("$.entries[0].actor").value("sysadmin"))
                .andExpect(jsonPath("$.entries[0].action").value("login"))
                .andExpect(jsonPath("$.entries[0].summary").value("登录成功（密码）"))
                .andExpect(jsonPath("$.entries[0].occurred_at", notNullValue()))
                .andExpect(jsonPath("$.entries[0].detail.success").value(true))
                .andExpect(jsonPath("$.entries[0].detail.ip", notNullValue()))
                .andExpect(jsonPath("$.entries[0].detail.token").doesNotExist());
    }

    @Test
    void systemAdminCanReadCourseAudit() throws Exception {
        jdbc.update("""
                INSERT INTO m2_course.course_audit_logs
                    (id, course_id, actor_account_id, action, summary, created_at)
                VALUES (?, ?, ?, 'COURSE_UPDATED', '修改课程结束日期', now())
                """, COURSE_AUDIT_ID, COURSE_ID, TEACHER_ID);
        try {
            String token = loginSysadmin();

            mockMvc.perform(get("/api/v1/system/audit")
                            .param("category", "course")
                            .param("keyword", "修改课程")
                            .param("limit", "10")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.category").value("course"))
                    .andExpect(jsonPath("$.entries", hasSize(1)))
                    .andExpect(jsonPath("$.entries[0].id").value(COURSE_AUDIT_ID.toString()))
                    .andExpect(jsonPath("$.entries[0].actor").value("test.teacher"))
                    .andExpect(jsonPath("$.entries[0].action").value("COURSE_UPDATED"))
                    .andExpect(jsonPath("$.entries[0].summary").value("修改课程结束日期"))
                    .andExpect(jsonPath("$.entries[0].detail.course_name").value("测试课程"))
                    .andExpect(jsonPath("$.entries[0].detail.course_id").value(COURSE_ID.toString()));
        } finally {
            jdbc.update("DELETE FROM m2_course.course_audit_logs WHERE id = ?", COURSE_AUDIT_ID);
        }
    }

    @Test
    void systemAdminCanReadClassroomEvents() throws Exception {
        jdbc.update("""
                INSERT INTO m3_classroom.sessions
                    (id, session_type, task_id, student_account_id, mode, status)
                VALUES (?, 'training', NULL, ?, 'free', 'preparing')
                """, SESSION_ID, STUDENT_ID);
        jdbc.update("""
                INSERT INTO m3_classroom.events
                    (id, session_id, seq, type, timestamp_ms, actor, target, payload, created_at)
                VALUES (?, ?, 1, 'classroom.state_changed', 1000, 'teacher', NULL,
                        '{"from":"lecturing","to":"qa"}'::jsonb, now())
                """, EVENT_ID, SESSION_ID);
        try {
            String token = loginSysadmin();

            mockMvc.perform(get("/api/v1/system/audit")
                            .param("category", "classroom")
                            .param("keyword", SESSION_ID.toString())
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.category").value("classroom"))
                    .andExpect(jsonPath("$.entries", hasSize(1)))
                    .andExpect(jsonPath("$.entries[0].id").value(EVENT_ID.toString()))
                    .andExpect(jsonPath("$.entries[0].actor").value("teacher"))
                    .andExpect(jsonPath("$.entries[0].action").value("classroom.state_changed"))
                    .andExpect(jsonPath("$.entries[0].summary").value("课堂阶段切换（lecturing → qa）"))
                    .andExpect(jsonPath("$.entries[0].detail.session_id").value(SESSION_ID.toString()))
                    .andExpect(jsonPath("$.entries[0].detail.seq").value(1))
                    .andExpect(jsonPath("$.entries[0].detail.payload.from").value("lecturing"))
                    .andExpect(jsonPath("$.entries[0].detail.payload.to").value("qa"));
        } finally {
            jdbc.update("DELETE FROM m3_classroom.sessions WHERE id = ?", SESSION_ID);
        }
    }

    @Test
    void rejectsInvalidAuditParameters() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/audit")
                        .param("category", "unknown")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
        mockMvc.perform(get("/api/v1/system/audit")
                        .param("category", "login")
                        .param("limit", "0")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
        mockMvc.perform(get("/api/v1/system/audit")
                        .param("category", "login")
                        .param("limit", "501")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
        mockMvc.perform(get("/api/v1/system/audit")
                        .param("category", "login")
                        .param("from", "2026-12-19T00:00:00Z")
                        .param("to", "2026-12-18T00:00:00Z")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
        mockMvc.perform(get("/api/v1/system/audit")
                        .param("category", "login")
                        .param("from", "not-a-time")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 6);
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
        String username = unique("审计测试" + type);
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
