package com.shijiangtai.m10search.application.index;

/** Source tables captured by Debezium and the key column each event carries. */
public enum SourceTable {
    COURSES("m2_course.courses", "id"),
    COURSE_TEACHERS("m2_course.course_teachers", "course_id"),
    COURSE_MAJORS("m2_course.course_majors", "course_id"),
    TASKS("m3_classroom.tasks", "id"),
    TASK_ASSIGNMENTS("m3_classroom.task_assignments", "task_id"),
    EVALUATIONS("m4_eval.evaluations", "id"),
    ISSUES("m4_eval.issues", "evaluation_id"),
    QUESTIONS("m5_question.questions", "id"),
    CATEGORIES("m5_question.categories", "category_id"),
    TEMPLATES("m6_training.training_templates", "id"),
    TRAINING_RECORDS("m6_training.training_records", "id");

    private final String qualifiedName;
    private final String keyField;

    SourceTable(String qualifiedName, String keyField) {
        this.qualifiedName = qualifiedName;
        this.keyField = keyField;
    }

    public String qualifiedName() {
        return qualifiedName;
    }

    public String keyField() {
        return keyField;
    }

    public static SourceTable fromTopic(String topic) {
        if (topic == null) {
            return null;
        }
        for (SourceTable table : values()) {
            if (topic.endsWith(table.qualifiedName)) {
                return table;
            }
        }
        return null;
    }
}
