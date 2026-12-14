package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeacherScoreTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID SUBMISSION_ID = UUID.randomUUID();
    private static final UUID TASK_ID = UUID.randomUUID();
    private static final UUID COURSE_ID = UUID.randomUUID();
    private static final UUID STUDENT_ID = UUID.randomUUID();
    private static final UUID GRADER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void keepsScoreFieldsAndDefaultsMissingDimensions() {
        TeacherScore score = score(null);

        assertThat(score.id()).isEqualTo(ID);
        assertThat(score.submissionId()).isEqualTo(SUBMISSION_ID);
        assertThat(score.scoringMode()).isEqualTo(ScoringMode.DIMENSION);
        assertThat(score.dimensionScores()).isEmpty();
        assertThat(score.teacherTotal()).isEqualByComparingTo("80.0");
        assertThat(score.version()).isEqualTo(1);
    }

    @Test
    void dimensionsAreImmutableCopy() {
        TeacherScore score = score(Map.of("content", new BigDecimal("80.0")));

        assertThat(score.dimensionScores()).containsEntry("content", new BigDecimal("80.0"));
        assertThatThrownBy(() -> score.dimensionScores().put("x", BigDecimal.ONE))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void nextVersionIncrementsAndReplacesEditableFields() {
        TeacherScore score = score(Map.of("content", new BigDecimal("80.0")));

        TeacherScore next = score.nextVersion(Map.of("content", new BigDecimal("90.0")),
                new BigDecimal("90.0"), "评语", GRADER, NOW.plusSeconds(60));

        assertThat(next.version()).isEqualTo(2);
        assertThat(next.dimensionScores()).containsEntry("content", new BigDecimal("90.0"));
        assertThat(next.teacherTotal()).isEqualByComparingTo("90.0");
        assertThat(next.comment()).isEqualTo("评语");
        assertThat(next.gradedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(next.updatedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(next.id()).isEqualTo(score.id());
        assertThat(next.scoringMode()).isEqualTo(score.scoringMode());
    }

    @Test
    void rejectsNonPositiveVersion() {
        assertThatThrownBy(() -> new TeacherScore(ID, SUBMISSION_ID, TASK_ID, COURSE_ID,
                STUDENT_ID, null, ScoringMode.DIMENSION, Map.of(), new BigDecimal("80.0"),
                null, 0, GRADER, NOW, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingRequiredFields() {
        assertThatThrownBy(() -> new TeacherScore(null, SUBMISSION_ID, TASK_ID, COURSE_ID,
                STUDENT_ID, null, ScoringMode.DIMENSION, Map.of(), new BigDecimal("80.0"),
                null, 1, GRADER, NOW, NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TeacherScore(ID, SUBMISSION_ID, TASK_ID, COURSE_ID,
                STUDENT_ID, null, ScoringMode.DIMENSION, Map.of(), null,
                null, 1, GRADER, NOW, NOW))
                .isInstanceOf(NullPointerException.class);
    }

    private TeacherScore score(Map<String, BigDecimal> dimensions) {
        return new TeacherScore(ID, SUBMISSION_ID, TASK_ID, COURSE_ID, STUDENT_ID, null,
                ScoringMode.DIMENSION, dimensions, new BigDecimal("80.0"), null, 1,
                GRADER, NOW, NOW);
    }
}
