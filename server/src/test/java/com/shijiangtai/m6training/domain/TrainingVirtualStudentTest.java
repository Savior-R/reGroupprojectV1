package com.shijiangtai.m6training.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrainingVirtualStudentTest {

    @Test
    void trimsTextAndKeepsRatios() {
        TrainingVirtualStudent student = new TrainingVirtualStudent(
                "  林小雨  ", "  avatar-01  ", "  活泼  ",
                new BigDecimal("0.25"), new BigDecimal("0.50"), new BigDecimal("0.75"),
                new BigDecimal("0.60"), new BigDecimal("0.40"), 1, 2);

        assertThat(student.name()).isEqualTo("林小雨");
        assertThat(student.avatar()).isEqualTo("avatar-01");
        assertThat(student.personalityText()).isEqualTo("活泼");
        assertThat(student.activity()).isEqualByComparingTo("0.25");
        assertThat(student.questionRate()).isEqualByComparingTo("0.50");
        assertThat(student.ability()).isEqualByComparingTo("0.75");
        assertThat(student.attentionBaseline()).isEqualByComparingTo("0.60");
        assertThat(student.disciplineProbability()).isEqualByComparingTo("0.40");
        assertThat(student.seatNo()).isEqualTo(1);
        assertThat(student.sortOrder()).isEqualTo(2);
    }

    @Test
    void rejectsBlankOrOversizedNameAndAvatar() {
        assertThatThrownBy(() -> student("  ", "avatar", 1))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
        assertThatThrownBy(() -> student("a".repeat(TrainingVirtualStudent.MAX_NAME_LENGTH + 1),
                "avatar", 1))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> student("甲", "  ", 1))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> student("甲", "a".repeat(TrainingVirtualStudent.MAX_AVATAR_LENGTH + 1), 1))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void rejectsOversizedPersonalityAndInvalidRatios() {
        assertThatThrownBy(() -> new TrainingVirtualStudent("甲", "avatar",
                "a".repeat(TrainingVirtualStudent.MAX_PERSONALITY_LENGTH + 1),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 1, 1))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> new TrainingVirtualStudent("甲", "avatar", "",
                new BigDecimal("-0.1"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 1, 1))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> new TrainingVirtualStudent("甲", "avatar", "",
                new BigDecimal("1.1"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 1, 1))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void rejectsInvalidSeatAndSortOrder() {
        assertThatThrownBy(() -> new TrainingVirtualStudent("甲", "avatar", "",
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 0, 1))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> new TrainingVirtualStudent("甲", "avatar", "",
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, 1, 0))
                .isInstanceOf(TrainingException.class);
    }

    @Test
    void requireGroupEnforcesOneToThirtyStudents() {
        assertThatThrownBy(() -> TrainingVirtualStudent.requireGroup(List.of()))
                .isInstanceOf(TrainingException.class)
                .extracting(exception -> ((TrainingException) exception).error())
                .isEqualTo(TrainingError.VALIDATION_ERROR);
        List<TrainingVirtualStudent> tooMany = java.util.stream.IntStream.rangeClosed(
                        1, TrainingVirtualStudent.MAX_STUDENTS + 1)
                .mapToObj(seat -> student("学生" + seat, seat))
                .toList();
        assertThatThrownBy(() -> TrainingVirtualStudent.requireGroup(tooMany))
                .isInstanceOf(TrainingException.class);
        assertThatThrownBy(() -> TrainingVirtualStudent.requireGroup(null))
                .isInstanceOf(NullPointerException.class);

        TrainingVirtualStudent.requireGroup(List.of(student("甲", 1)));
    }

    private TrainingVirtualStudent student(String name, int seat) {
        return student(name, "avatar", seat);
    }

    private TrainingVirtualStudent student(String name, String avatar, int seat) {
        return new TrainingVirtualStudent(name, avatar, "",
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, seat, seat);
    }
}
