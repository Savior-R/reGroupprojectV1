package com.shijiangtai.m10search.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * M10 searchable object types (18 §3.2).
 *
 * <p>Each type maps to one Elasticsearch index alias. The alias stays stable
 * across full rebuilds; the physical index behind it is versioned.
 */
public enum SearchType {
    COURSE("course", "课程", "course_v1"),
    TASK("task", "任务", "task_v1"),
    REPORT("report", "报告", "report_v1"),
    QUESTION("question", "题库", "question_v1"),
    TEMPLATE("template", "训练模板", "template_v1");

    private final String code;
    private final String label;
    private final String alias;

    SearchType(String code, String label, String alias) {
        this.code = code;
        this.label = label;
        this.alias = alias;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String alias() {
        return alias;
    }

    public static Optional<SearchType> fromCode(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(type -> type.code.equals(normalized))
                .findFirst();
    }

    public static List<SearchType> ordered() {
        return List.of(values());
    }
}
