package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.command.SaveTeacherScoreCommand;
import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.BatchRowView;
import com.shijiangtai.m7teacher.application.view.BatchSaveView;
import com.shijiangtai.m7teacher.application.view.TeacherScoreSaveView;
import com.shijiangtai.m7teacher.domain.M7ErrorCode;
import com.shijiangtai.m7teacher.domain.M7Exception;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.m7teacher.domain.ScoringMode;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TeacherScoreBatchServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID OTHER_TASK = UUID.randomUUID();
    private static final UUID TEACHER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private TeacherScoreService teacherScoreService;
    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private UpstreamQueryPort upstream;

    @InjectMocks
    private TeacherScoreBatchService service;

    private final CurrentUser teacher = new CurrentUser(new AccountId(TEACHER_ID),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);

    @Test
    void rejectsEmptyAndOversizedBatches() {
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context());

        assertThatThrownBy(() -> service.save(teacher, TASK_ID, null))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> service.save(teacher, TASK_ID, List.of()))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.VALIDATION_ERROR);

        List<SaveTeacherScoreCommand> tooMany = Collections.nCopies(101,
                command(UUID.randomUUID()));
        assertThatThrownBy(() -> service.save(teacher, TASK_ID, tooMany))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
        verifyNoInteractions(teacherScoreService, upstream);
    }

    @Test
    void saveReturnsPerRowResultsAndContinuesAfterFailures() {
        UUID sub1 = UUID.randomUUID();
        UUID sub2 = UUID.randomUUID();
        UUID sub3 = UUID.randomUUID();
        UUID sub4 = UUID.randomUUID();
        UUID sub5 = UUID.randomUUID();
        SaveTeacherScoreCommand command1 = command(sub1);
        SaveTeacherScoreCommand command2 = command(sub2);
        SaveTeacherScoreCommand command3 = command(sub3);
        SaveTeacherScoreCommand command4 = command(sub4);
        SaveTeacherScoreCommand command5 = command(sub5);
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(context());
        when(upstream.findSubmission(sub1)).thenReturn(Optional.empty());
        when(upstream.findSubmission(sub2)).thenReturn(Optional.of(submission(sub2, OTHER_TASK)));
        when(upstream.findSubmission(sub3)).thenReturn(Optional.of(submission(sub3, TASK_ID)));
        when(upstream.findSubmission(sub4)).thenReturn(Optional.of(submission(sub4, TASK_ID)));
        when(upstream.findSubmission(sub5)).thenReturn(Optional.of(submission(sub5, TASK_ID)));
        when(teacherScoreService.save(teacher, sub3, command3))
                .thenReturn(new TeacherScoreSaveView(null, null));
        when(teacherScoreService.save(teacher, sub4, command4))
                .thenThrow(new M7Exception(M7ErrorCode.TEACHER_SCORE_CONFLICT, "conflict"));
        when(teacherScoreService.save(teacher, sub5, command5))
                .thenThrow(new RuntimeException("boom"));

        List<SaveTeacherScoreCommand> commands = new ArrayList<>();
        commands.add(null);
        commands.add(command1);
        commands.add(command2);
        commands.add(command3);
        commands.add(command4);
        commands.add(command5);

        BatchSaveView view = service.save(teacher, TASK_ID, commands);

        assertThat(view.successCount()).isEqualTo(1);
        assertThat(view.failureCount()).isEqualTo(5);
        assertThat(view.results()).hasSize(6);
        BatchRowView nullCommand = view.results().get(0);
        assertThat(nullCommand.ok()).isFalse();
        assertThat(nullCommand.errorCode()).isEqualTo(M7ErrorCode.SUBMISSION_NOT_SUBMITTED.name());
        assertThat(view.results().get(1).errorCode())
                .isEqualTo(M7ErrorCode.SUBMISSION_NOT_SUBMITTED.name());
        assertThat(view.results().get(2).message()).isEqualTo("提交件不属于该任务");
        BatchRowView success = view.results().get(3);
        assertThat(success.ok()).isTrue();
        assertThat(success.submissionId()).isEqualTo(sub3);
        BatchRowView domainFailure = view.results().get(4);
        assertThat(domainFailure.ok()).isFalse();
        assertThat(domainFailure.errorCode()).isEqualTo(M7ErrorCode.TEACHER_SCORE_CONFLICT.name());
        assertThat(domainFailure.message()).isEqualTo("conflict");
        BatchRowView runtimeFailure = view.results().get(5);
        assertThat(runtimeFailure.errorCode()).isEqualTo(M7ErrorCode.INTERNAL_ERROR.name());
        assertThat(runtimeFailure.message()).isEqualTo("保存失败，请重试");
    }

    private TaskContext context() {
        return new TaskContext(
                new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程", "active",
                        NOW.plusSeconds(3600), null),
                new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题", "published",
                        Map.of()),
                Rubric.fromSnapshot("free", Map.of()));
    }

    private UpstreamQueryPort.Submission submission(UUID submissionId, UUID taskId) {
        return new UpstreamQueryPort.Submission(submissionId, taskId, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), NOW, "submitted");
    }

    private SaveTeacherScoreCommand command(UUID submissionId) {
        return new SaveTeacherScoreCommand(submissionId, ScoringMode.TOTAL, Map.of(),
                new BigDecimal("80.0"), null, 0);
    }
}
