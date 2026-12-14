package com.shijiangtai.m6training.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

final class TrainingTestData {

    static final UUID SCHOOL_ID = UUID.randomUUID();
    static final UUID OWNER_ID = UUID.randomUUID();
    static final UUID TEMPLATE_ID = UUID.randomUUID();
    static final UUID PUBLICATION_ID = UUID.randomUUID();
    static final UUID SESSION_ID = UUID.randomUUID();
    static final UUID COURSE_ID = UUID.randomUUID();
    static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    static final Instant LATER = NOW.plusSeconds(600);

    private TrainingTestData() {
    }

    static TrainingConfigSnapshot config() {
        return TrainingConfigSnapshot.of(
                TrainingLevel.PROGRESSIVE,
                "课题",
                null,
                new TrainingDuration(600, 1200),
                TrainingDefaults.weights(),
                TrainingDefaults.defaultVirtualStudents(),
                null);
    }

    static TrainingVirtualStudent student(String name, int seat) {
        BigDecimal half = new BigDecimal("0.50");
        return new TrainingVirtualStudent(name, "avatar", "", half, half, half, half, half,
                seat, seat);
    }
}
