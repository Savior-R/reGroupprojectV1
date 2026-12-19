package com.shijiangtai.m1auth.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 管理员拆分与系统数据大屏（V27、20）：
 *
 * <ul>
 *   <li>初始唯一系统管理员 sysadmin 保存在数据库；登录角色为 system_admin，无 school_id
 *   <li>公开注册不能创建 system_admin
 *   <li>系统管理员可访问 /api/v1/system/**，不能访问 /api/v1/admin/** 或学校业务 API
 *   <li>学校管理员 / 教师 / 学生不能访问 /api/v1/system/**
 * </ul>
 */
@AutoConfigureMockMvc
class SystemAdminIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void seededSystemAdminCanLoginAndReadOwnProfile() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("sysadmin"))
                .andExpect(jsonPath("$.account_type").value("system_admin"))
                .andExpect(jsonPath("$.roles", hasItem("system_admin")))
                .andExpect(jsonPath("$.school_id").value(nullValue()));
        mockMvc.perform(get("/api/v1/auth/security/events")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void publicRegistrationCannotCreateSystemAdmin() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"account_type":"system_admin","username":"%s","password":"%s"}
                                """.formatted(unique("注册系统管理员"), PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void systemAdminCanReadDashboardOverview() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/dashboard/overview")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated_at", notNullValue()))
                .andExpect(jsonPath("$.days").value(7))
                .andExpect(jsonPath("$.counts.schools").isNumber())
                .andExpect(jsonPath("$.counts.accounts").isNumber())
                .andExpect(jsonPath("$.counts.students").isNumber())
                .andExpect(jsonPath("$.counts.system_admins").value(1))
                .andExpect(jsonPath("$.trends.labels.length()").value(7))
                .andExpect(jsonPath("$.trends.accounts.length()").value(7))
                .andExpect(jsonPath("$.accounts_by_role").isArray())
                .andExpect(jsonPath("$.tasks_by_mode").isArray())
                .andExpect(jsonPath("$.evaluations_by_status").isArray())
                .andExpect(jsonPath("$.top_schools").isArray());

        mockMvc.perform(get("/api/v1/system/dashboard/overview")
                        .param("days", "30")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days").value(30))
                .andExpect(jsonPath("$.trends.labels.length()").value(30));
    }

    @Test
    void dashboardRejectsOutOfRangeOrNonNumericDays() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/system/dashboard/overview")
                        .param("days", "0")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
        mockMvc.perform(get("/api/v1/system/dashboard/overview")
                        .param("days", "abc")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void systemAdminCannotUseSchoolAdminOrSchoolBusinessApis() throws Exception {
        String token = loginSysadmin();

        mockMvc.perform(get("/api/v1/admin/majors").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/schools")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"系统管理员不能建校\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/courses").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void schoolAdminTeacherStudentCannotUseSystemApis() throws Exception {
        String admin = register("admin");
        String teacher = register("teacher");
        String student = register("student");

        for (String token : new String[] {admin, teacher, student}) {
            mockMvc.perform(get("/api/v1/system/dashboard/overview")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/system/logs")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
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
        String username = unique("系统管理测试" + type);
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
