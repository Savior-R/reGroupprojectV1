package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.GradingSubmissionQueryService.ExportRows;
import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.AiScoreView;
import com.shijiangtai.m7teacher.application.view.FinalScoreRow;
import com.shijiangtai.m7teacher.application.view.GradingConfigView;
import com.shijiangtai.m7teacher.application.view.GradingSubmissionRow;
import com.shijiangtai.m7teacher.application.view.TeacherScoreRow;
import com.shijiangtai.m7teacher.domain.M7ErrorCode;
import com.shijiangtai.m7teacher.domain.M7Exception;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CsvExportServiceExportTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID CLASS_ID = UUID.randomUUID();
    private static final UUID STUDENT_1 = UUID.randomUUID();
    private static final UUID STUDENT_2 = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private GradingSubmissionQueryService submissionQueryService;
    @Mock
    private UpstreamQueryPort upstream;

    @InjectMocks
    private CsvExportService service;

    private final CurrentUser teacher = new CurrentUser(new AccountId(TEACHER_ID),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);

    @Test
    void exportWritesBomHeaderRowsAndProtectedCells() {
        GradingSubmissionRow submitted = new GradingSubmissionRow(
                UUID.randomUUID(), STUDENT_1, "=cmd", CLASS_ID, "一班,二班", CLASS_ID,
                "active", UUID.randomUUID(), "submitted", NOW,
                new AiScoreView(UUID.randomUUID(), "completed", new java.math.BigDecimal("90.0"),
                        Map.of()),
                new TeacherScoreRow(UUID.randomUUID(), "dimension", Map.of(),
                        new java.math.BigDecimal("80.0"), "不错", 1, TEACHER_ID, NOW),
                new FinalScoreRow("completed", new java.math.BigDecimal("90.0"),
                        new java.math.BigDecimal("80.0"), new java.math.BigDecimal("87.0"),
                        Map.of("content", new java.math.BigDecimal("87.0")), null, NOW));
        GradingSubmissionRow notSubmitted = new GradingSubmissionRow(
                null, STUDENT_2, "学生乙", CLASS_ID, "二班", CLASS_ID, "left",
                UUID.randomUUID(), "in_progress", null, null, null, null);
        ExportRows export = new ExportRows(context(), config(),
                List.of(submitted, notSubmitted));
        when(submissionQueryService.exportRows(teacher, TASK_ID, CLASS_ID, "completed", "学生"))
                .thenReturn(export);
        when(upstream.findAccounts(any())).thenReturn(Map.of(TEACHER_ID,
                new UpstreamQueryPort.Account(TEACHER_ID, "教师甲", null, SCHOOL_ID)));

        byte[] bytes = service.export(teacher, TASK_ID, CLASS_ID, "completed", "学生");

        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(bytes[1]).isEqualTo((byte) 0xBB);
        assertThat(bytes[2]).isEqualTo((byte) 0xBF);
        String csv = new String(bytes, StandardCharsets.UTF_8);
        assertThat(csv).contains("任务,课程,班级,学生姓名,账号ID,学生状态,提交时间,AI总分,教师总分,"
                + "最终总分,教学内容,教学表达,教师评语,成绩状态,评分教师,评分时间\r\n");
        assertThat(csv).contains("'=cmd");
        assertThat(csv).contains("\"一班,二班\"");
        assertThat(csv).contains("2026-01-01 00:00:00");
        assertThat(csv).contains("90.0,80.0,87.0,87.0,");
        assertThat(csv).contains("不错,已完成,教师甲,2026-01-01 00:00:00");
        assertThat(csv).contains("学生乙");
        assertThat(csv).contains("已退课");
        assertThat(csv).contains("未提交");
        assertThat(CsvExportService.fileName(TASK_ID, NOW))
                .isEqualTo("task-" + TASK_ID + "-scores-202601010000.csv");
    }

    @Test
    void exportRejectsMoreThanTenThousandRows() {
        GradingSubmissionRow row = new GradingSubmissionRow(
                null, STUDENT_1, "学生", null, null, null, "active", null, "not_started",
                null, null, null, null);
        ExportRows export = new ExportRows(context(), config(),
                Collections.nCopies(CsvExportService.MAX_ROWS + 1, row));
        when(submissionQueryService.exportRows(teacher, TASK_ID, null, null, null))
                .thenReturn(export);

        assertThatThrownBy(() -> service.export(teacher, TASK_ID, null, null, null))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.EXPORT_TOO_LARGE);
    }

    private TaskContext context() {
        return new TaskContext(
                new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程", "active",
                        NOW.plusSeconds(3600), null),
                new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题", "published",
                        Map.of()),
                Rubric.fromSnapshot("free", Map.of()));
    }

    private GradingConfigView config() {
        return new GradingConfigView(TASK_ID, COURSE_ID, "free",
                List.of("content", "expression"), Map.of("content", 60, "expression", 40),
                70, 30, "dimension", 1, null, true, false);
    }
}
