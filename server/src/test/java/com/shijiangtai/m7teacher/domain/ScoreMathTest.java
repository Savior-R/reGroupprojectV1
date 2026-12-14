package com.shijiangtai.m7teacher.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScoreMathTest {

    @Test
    void roundsToOneDecimalHalfUp() {
        assertThat(ScoreMath.round1(new BigDecimal("84.55"))).isEqualByComparingTo("84.6");
        assertThat(ScoreMath.round1(new BigDecimal("84.44"))).isEqualByComparingTo("84.4");
        assertThat(ScoreMath.round1(new BigDecimal("84"))).isEqualByComparingTo("84.0");
    }

    @Test
    void requireScoreAcceptsZeroToOneHundredWithOneDecimal() {
        assertThat(ScoreMath.requireScore(new BigDecimal("0"), "score"))
                .isEqualByComparingTo("0.0");
        assertThat(ScoreMath.requireScore(new BigDecimal("100"), "score"))
                .isEqualByComparingTo("100.0");
        assertThat(ScoreMath.requireScore(new BigDecimal("90.5"), "score"))
                .isEqualByComparingTo("90.5");
    }

    @Test
    void requireScoreRejectsMissingOutOfRangeOrTooPreciseValues() {
        assertThatThrownBy(() -> ScoreMath.requireScore(null, "score"))
                .isInstanceOf(M7Exception.class)
                .extracting(exception -> ((M7Exception) exception).code())
                .isEqualTo(M7ErrorCode.TEACHER_SCORE_INVALID);
        assertThatThrownBy(() -> ScoreMath.requireScore(new BigDecimal("-0.1"), "score"))
                .isInstanceOf(M7Exception.class);
        assertThatThrownBy(() -> ScoreMath.requireScore(new BigDecimal("100.1"), "score"))
                .isInstanceOf(M7Exception.class);
        assertThatThrownBy(() -> ScoreMath.requireScore(new BigDecimal("90.55"), "score"))
                .isInstanceOf(M7Exception.class);
    }

    @Test
    void weightedAverageSkipsMissingScoresAndRounds() {
        BigDecimal result = ScoreMath.weightedAverage(
                Map.of("content", new BigDecimal("90"), "expression", new BigDecimal("80")),
                Map.of("content", 30, "expression", 20, "time", 15));

        assertThat(result).isEqualByComparingTo("43.0");
        assertThat(ScoreMath.weightedAverage(Map.of(), Map.of("content", 100)))
                .isEqualByComparingTo("0.0");
    }
}
