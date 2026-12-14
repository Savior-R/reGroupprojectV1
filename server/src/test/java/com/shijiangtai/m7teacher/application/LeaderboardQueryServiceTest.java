package com.shijiangtai.m7teacher.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.shijiangtai.m7teacher.application.port.UpstreamQueryPort;
import com.shijiangtai.m7teacher.application.view.LeaderboardItem;
import com.shijiangtai.m7teacher.application.view.LeaderboardView;
import com.shijiangtai.m7teacher.domain.FinalScore;
import com.shijiangtai.m7teacher.domain.FinalScoreRepository;
import com.shijiangtai.m7teacher.domain.FinalScoreStatus;
import com.shijiangtai.m7teacher.domain.Rubric;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LeaderboardQueryServiceTest {

    private static final UUID SCHOOL_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID CLASS_A = UUID.randomUUID();
    private static final UUID CLASS_B = UUID.randomUUID();
    private static final UUID STUDENT_1 = UUID.randomUUID();
    private static final UUID STUDENT_2 = UUID.randomUUID();
    private static final UUID STUDENT_3 = UUID.randomUUID();
    private static final UUID STUDENT_4 = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    private M7AccessPolicy accessPolicy;
    @Mock
    private UpstreamQueryPort upstream;
    @Mock
    private FinalScoreRepository finalScoreRepository;

    private LeaderboardQueryService service;

    private final CurrentUser teacher = new CurrentUser(new AccountId(UUID.randomUUID()),
            new SchoolId(SCHOOL_ID), AccountType.TEACHER);

    @BeforeEach
    void setUp() {
        service = new LeaderboardQueryService(accessPolicy, upstream, finalScoreRepository);
    }

    @Test
    void leaderboardOrdersCompletedScoresWithTieBreakersAndPagination() {
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(
                new TaskContext(new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程",
                        "active", NOW.plusSeconds(3600), null),
                        new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题",
                                "published", Map.of()),
                        Rubric.fromSnapshot("free", Map.of())));
        when(finalScoreRepository.findByTaskId(TASK_ID)).thenReturn(List.of(
                completed(STUDENT_1, "90.0", "80.0", "90.0", CLASS_A),
                completed(STUDENT_2, "80.0", "80.0", "80.0", CLASS_A),
                completed(STUDENT_3, "80.0", "85.0", "70.0", CLASS_A),
                pending(STUDENT_4, CLASS_A),
                completed(UUID.randomUUID(), "85.0", "80.0", "80.0", CLASS_B)));
        when(upstream.findAccounts(any())).thenReturn(Map.of(
                STUDENT_1, new UpstreamQueryPort.Account(STUDENT_1, "学生甲", CLASS_A, SCHOOL_ID),
                STUDENT_2, new UpstreamQueryPort.Account(STUDENT_2, "学生乙", CLASS_A, SCHOOL_ID),
                STUDENT_3, new UpstreamQueryPort.Account(STUDENT_3, "学生丙", CLASS_A, SCHOOL_ID)));
        when(upstream.findClassNames(any())).thenReturn(Map.of(CLASS_A, "一班"));

        LeaderboardView firstPage = service.leaderboard(teacher, TASK_ID, CLASS_A, 1, 2);

        assertThat(firstPage.taskId()).isEqualTo(TASK_ID);
        assertThat(firstPage.classId()).isEqualTo(CLASS_A);
        assertThat(firstPage.total()).isEqualTo(3);
        assertThat(firstPage.page()).isEqualTo(1);
        assertThat(firstPage.size()).isEqualTo(2);
        assertThat(firstPage.items()).hasSize(2);
        LeaderboardItem first = firstPage.items().get(0);
        assertThat(first.rank()).isEqualTo(1);
        assertThat(first.studentAccountId()).isEqualTo(STUDENT_1);
        assertThat(first.studentName()).isEqualTo("学生甲");
        assertThat(first.className()).isEqualTo("一班");
        assertThat(first.finalTotal()).isEqualByComparingTo("90.0");
        LeaderboardItem second = firstPage.items().get(1);
        assertThat(second.rank()).isEqualTo(2);
        assertThat(second.studentAccountId()).isEqualTo(STUDENT_3);
        assertThat(second.teacherTotal()).isEqualByComparingTo("85.0");

        LeaderboardView secondPage = service.leaderboard(teacher, TASK_ID, CLASS_A, 2, 2);
        assertThat(secondPage.items()).singleElement().satisfies(item -> {
            assertThat(item.rank()).isEqualTo(3);
            assertThat(item.studentAccountId()).isEqualTo(STUDENT_2);
        });
    }

    @Test
    void leaderboardFallsBackWhenAccountOrClassIsMissing() {
        when(accessPolicy.requireTeacherTask(teacher, TASK_ID)).thenReturn(
                new TaskContext(new UpstreamQueryPort.Course(COURSE_ID, SCHOOL_ID, "课程",
                        "active", NOW.plusSeconds(3600), null),
                        new UpstreamQueryPort.Task(TASK_ID, COURSE_ID, "free", "课题",
                                "published", Map.of()),
                        Rubric.fromSnapshot("free", Map.of())));
        when(finalScoreRepository.findByTaskId(TASK_ID))
                .thenReturn(List.of(completed(STUDENT_1, "90.0", "80.0", "90.0", null)));
        when(upstream.findAccounts(any())).thenReturn(Map.of());
        when(upstream.findClassNames(any())).thenReturn(Map.of());

        LeaderboardView view = service.leaderboard(teacher, TASK_ID, null, 1, 10);

        assertThat(view.items()).singleElement().satisfies(item -> {
            assertThat(item.studentName()).isEqualTo(STUDENT_1.toString());
            assertThat(item.className()).isEqualTo("未分班");
        });
    }

    private FinalScore completed(UUID studentId, String finalTotal, String teacherTotal,
            String aiTotal, UUID classId) {
        return new FinalScore(UUID.randomUUID(), TASK_ID, COURSE_ID, studentId, null, null,
                new BigDecimal(aiTotal), new BigDecimal(teacherTotal),
                new BigDecimal(finalTotal), Map.of(), FinalScoreStatus.COMPLETED, classId, 1,
                null, null, NOW);
    }

    private FinalScore pending(UUID studentId, UUID classId) {
        return new FinalScore(UUID.randomUUID(), TASK_ID, COURSE_ID, studentId, null, null,
                new BigDecimal("70.0"), null, null, Map.of(), FinalScoreStatus.PENDING_AI,
                classId, 1, null, null, NOW);
    }
}
