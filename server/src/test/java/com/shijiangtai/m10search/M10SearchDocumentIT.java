package com.shijiangtai.m10search;

import static org.assertj.core.api.Assertions.assertThat;

import com.shijiangtai.m10search.application.SearchDocumentBatch;
import com.shijiangtai.m10search.application.SearchDocumentRepository;
import com.shijiangtai.m10search.domain.SearchDocument;
import com.shijiangtai.m10search.domain.SearchType;
import com.shijiangtai.m3classroom.persistence.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M10 document assembly against the real PostgreSQL schema (18 §3 / §5.2). */
class M10SearchDocumentIT extends PostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SearchDocumentRepository repository;

    private UUID schoolId;
    private UUID majorId;
    private UUID teacherId;
    private UUID studentId;
    private UUID courseId;
    private UUID taskId;
    private UUID categoryId;
    private UUID questionId;
    private UUID templateId;
    private UUID sessionId;
    private UUID submissionId;
    private UUID evaluationId;
    private UUID issueId;

    @BeforeEach
    void setUpData() {
        schoolId = UUID.randomUUID();
        majorId = UUID.randomUUID();
        teacherId = UUID.randomUUID();
        studentId = UUID.randomUUID();
        courseId = UUID.randomUUID();
        taskId = UUID.randomUUID();
        categoryId = UUID.randomUUID();
        questionId = UUID.randomUUID();
        templateId = UUID.randomUUID();
        sessionId = UUID.randomUUID();
        submissionId = UUID.randomUUID();
        evaluationId = UUID.randomUUID();
        issueId = UUID.randomUUID();

        jdbc.update("INSERT INTO m1_auth.schools (id, name) VALUES (?, ?)",
                schoolId, "M10 IT School " + schoolId);
        insertAccount(teacherId, "m10-teacher-" + teacherId, "teacher");
        insertAccount(studentId, "m10-student-" + studentId, "student");
        jdbc.update("INSERT INTO m1_auth.majors (id, school_id, name) VALUES (?, ?, ?)",
                majorId, schoolId, "数学教学论专业");

        jdbc.update("""
                INSERT INTO m2_course.courses
                    (id, school_id, name, code, description, created_by, status)
                VALUES (?, ?, ?, ?, ?, ?, 'active')
                """, courseId, schoolId, "M10 数学教学论", "MATH-M10",
                "面向数学师范生的教学论课程", teacherId);
        jdbc.update("""
                INSERT INTO m2_course.course_teachers
                    (id, course_id, account_id, status)
                VALUES (?, ?, ?, 'active')
                """, UUID.randomUUID(), courseId, teacherId);
        jdbc.update("INSERT INTO m2_course.course_majors (course_id, major_id) VALUES (?, ?)",
                courseId, majorId);

        jdbc.update("""
                INSERT INTO m3_classroom.tasks
                    (id, course_id, mode, topic, duration_recommended_seconds,
                     duration_max_seconds, status, created_by, config_version)
                VALUES (?, ?, 'free', ?, 600, 900, 'published', ?, 1)
                """, taskId, courseId, "荷塘月色 · 自由试讲", teacherId);
        jdbc.update("""
                INSERT INTO m3_classroom.task_assignments
                    (id, task_id, student_account_id, status)
                VALUES (?, ?, ?, 'assigned')
                """, UUID.randomUUID(), taskId, studentId);

        jdbc.update("""
                INSERT INTO m5_question.categories
                    (id, school_id, name, status)
                VALUES (?, ?, ?, 'active')
                """, categoryId, schoolId, "课堂管理");
        jdbc.update("""
                INSERT INTO m5_question.questions
                    (id, school_id, category_id, stem, answer_points, status)
                VALUES (?, ?, ?, ?, ?, 'active')
                """, questionId, schoolId, categoryId,
                "结构化面试：如何处理课堂突发情况", "绝密答案要点不应进入索引");

        jdbc.update("""
                INSERT INTO m6_training.training_templates
                    (id, school_id, owner_account_id, owner_role, name,
                     source_type, training_level, classroom_mode,
                     config_snapshot, status)
                VALUES (?, ?, ?, 'teacher', ?, 'manual', 'progressive', 'free',
                        ?::jsonb, 'active')
                """, templateId, schoolId, teacherId, "荷塘月色训练模板",
                "{\"schema_version\":2,\"topic\":\"荷塘月色\",\"training_level\":\"progressive\"}");

        jdbc.update("""
                INSERT INTO m3_classroom.sessions
                    (id, session_type, task_id, course_id, student_account_id,
                     mode, status, attempt_no)
                VALUES (?, 'task', ?, ?, ?, 'free', 'submitted', 1)
                """, sessionId, taskId, courseId, studentId);
        jdbc.update("""
                INSERT INTO m3_classroom.submissions
                    (id, task_id, student_account_id, session_id, status)
                VALUES (?, ?, ?, ?, 'submitted')
                """, submissionId, taskId, studentId, sessionId);
        jdbc.update("""
                INSERT INTO m4_eval.evaluations
                    (id, source_type, source_id, submission_id, session_id,
                     task_id, course_id, student_account_id, mode, status, total_score)
                VALUES (?, 'task_submission', ?, ?, ?, ?, ?, ?, 'free', 'completed', 88.5)
                """, evaluationId, submissionId, submissionId, sessionId,
                taskId, courseId, studentId);
        jdbc.update("""
                INSERT INTO m4_eval.issues
                    (id, evaluation_id, dimension, severity, evidence, suggestion,
                     is_suggestion, sort_order)
                VALUES (?, ?, 'content', 'high', ?, ?, false, 0)
                """, issueId, evaluationId, "课堂节奏偏快", "增加师生互动环节");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM m4_eval.issues WHERE id = ?", issueId);
        jdbc.update("DELETE FROM m4_eval.evaluations WHERE id = ?", evaluationId);
        jdbc.update("DELETE FROM m3_classroom.submissions WHERE id = ?", submissionId);
        jdbc.update("DELETE FROM m3_classroom.sessions WHERE id = ?", sessionId);
        jdbc.update("DELETE FROM m3_classroom.task_assignments WHERE task_id = ?", taskId);
        jdbc.update("DELETE FROM m3_classroom.tasks WHERE id = ?", taskId);
        jdbc.update("DELETE FROM m6_training.training_templates WHERE id = ?", templateId);
        jdbc.update("DELETE FROM m5_question.questions WHERE id = ?", questionId);
        jdbc.update("DELETE FROM m5_question.categories WHERE id = ?", categoryId);
        jdbc.update("DELETE FROM m2_course.course_majors WHERE course_id = ?", courseId);
        jdbc.update("DELETE FROM m2_course.course_teachers WHERE course_id = ?", courseId);
        jdbc.update("DELETE FROM m2_course.courses WHERE id = ?", courseId);
        jdbc.update("DELETE FROM m1_auth.majors WHERE id = ?", majorId);
        jdbc.update("DELETE FROM m1_auth.accounts WHERE school_id = ?", schoolId);
        jdbc.update("DELETE FROM m1_auth.schools WHERE id = ?", schoolId);
    }

    @Test
    void assemblesOnlyAllowedFieldsForEveryObjectType() {
        SearchDocument course = repository.find(SearchType.COURSE, courseId).orElseThrow();
        assertThat(course.title()).isEqualTo("M10 数学教学论");
        assertThat(course.description()).contains("MATH-M10").contains("数学师范生");
        assertThat(course.body()).contains("m10-teacher-" + teacherId).contains("数学教学论专业");
        assertThat(course.teacherAccountIds()).containsExactly(teacherId);

        SearchDocument task = repository.find(SearchType.TASK, taskId).orElseThrow();
        assertThat(task.title()).isEqualTo("荷塘月色 · 自由试讲");
        assertThat(task.courseId()).isEqualTo(courseId);
        assertThat(task.courseName()).isEqualTo("M10 数学教学论");
        assertThat(task.teacherAccountIds()).containsExactly(teacherId);
        assertThat(task.assigneeAccountIds()).containsExactly(studentId);

        SearchDocument question = repository.find(SearchType.QUESTION, questionId).orElseThrow();
        assertThat(question.title()).isEqualTo("结构化面试：如何处理课堂突发情况");
        assertThat(question.description()).isEqualTo("课堂管理");
        assertThat(question.body()).doesNotContain("绝密答案要点");

        SearchDocument template = repository.find(SearchType.TEMPLATE, templateId).orElseThrow();
        assertThat(template.title()).isEqualTo("荷塘月色训练模板");
        assertThat(template.description()).contains("荷塘月色").contains("进阶训练");
        assertThat(template.ownerAccountId()).isEqualTo(teacherId);
        assertThat(template.meta()).containsEntry("owner_role", "teacher");

        SearchDocument report = repository.find(SearchType.REPORT, evaluationId).orElseThrow();
        assertThat(report.studentAccountId()).isEqualTo(studentId);
        assertThat(report.schoolId()).isEqualTo(schoolId);
        assertThat(report.courseId()).isEqualTo(courseId);
        assertThat(report.body()).contains("课堂节奏偏快").contains("增加师生互动环节");
        assertThat(report.meta()).containsKey("final_score");
        assertThat((java.math.BigDecimal) report.meta().get("final_score"))
                .isEqualByComparingTo("88.5");

        assertThat(repository.findIds(SearchType.COURSE, null, 10)).contains(courseId);
        assertThat(repository.findIds(SearchType.COURSE, new UUID(0L, 0L), 10))
                .contains(courseId);
        SearchDocumentBatch batch = repository.findBatch(SearchType.COURSE, null, 10);
        assertThat(batch.documents()).extracting(SearchDocument::id).contains(courseId);
        assertThat(batch.scannedIds()).contains(courseId);
        assertThat(repository.findTaskIdsByCourse(courseId)).containsExactly(taskId);
        assertThat(repository.findQuestionIdsByCategory(categoryId)).containsExactly(questionId);
    }

    private void insertAccount(UUID id, String username, String typeCode) {
        jdbc.update("""
                INSERT INTO m1_auth.accounts (id, username, password_hash, account_type_id, school_id)
                SELECT ?, ?, 'x', id, ? FROM m1_auth.account_types WHERE code = ?
                """, id, username, schoolId, typeCode);
    }
}
