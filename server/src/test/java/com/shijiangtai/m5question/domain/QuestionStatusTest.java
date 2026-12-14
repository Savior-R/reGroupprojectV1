package com.shijiangtai.m5question.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import org.junit.jupiter.api.Test;

class QuestionStatusTest {

    @Test
    void exposesWireValues() {
        assertThat(QuestionStatus.ACTIVE.wireValue()).isEqualTo("active");
        assertThat(QuestionStatus.INACTIVE.wireValue()).isEqualTo("inactive");
    }

    @Test
    void parsesKnownWireValues() {
        assertThat(QuestionStatus.fromWire("active")).isEqualTo(QuestionStatus.ACTIVE);
        assertThat(QuestionStatus.fromWire("inactive")).isEqualTo(QuestionStatus.INACTIVE);
    }

    @Test
    void rejectsUnknownWireValue() {
        assertThatThrownBy(() -> QuestionStatus.fromWire("deleted"))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThatThrownBy(() -> QuestionStatus.fromWire(null))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
