package com.shijiangtai.m9chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.shijiangtai.m3classroom.persistence.PostgresIntegrationTest;
import com.shijiangtai.m9chat.application.ChatApplicationService;
import com.shijiangtai.m9chat.application.view.ChatContactView;
import com.shijiangtai.m9chat.application.view.ChatMessageView;
import com.shijiangtai.m9chat.application.view.ChatThreadView;
import com.shijiangtai.shared.application.AccountType;
import com.shijiangtai.shared.application.CurrentUser;
import com.shijiangtai.shared.domain.AccountId;
import com.shijiangtai.shared.domain.SchoolId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** M9 directory + conversation flow against the real PostgreSQL schema (V23). */
class M9ChatIT extends PostgresIntegrationTest {

    private static final UUID STUDENT_TYPE =
            UUID.fromString("00000000-0000-0000-0000-000000000101");
    private static final UUID TEACHER_TYPE =
            UUID.fromString("00000000-0000-0000-0000-000000000102");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ChatApplicationService chat;

    private UUID schoolId;
    private UUID teacherId;
    private UUID studentId;
    private UUID classmateId;
    private UUID outsiderId;
    private UUID courseId;

    @BeforeEach
    void setUpData() {
        schoolId = UUID.randomUUID();
        teacherId = UUID.randomUUID();
        studentId = UUID.randomUUID();
        classmateId = UUID.randomUUID();
        outsiderId = UUID.randomUUID();
        courseId = UUID.randomUUID();

        jdbc.update("INSERT INTO m1_auth.schools (id, name) VALUES (?, ?)",
                schoolId, "M9 IT School " + schoolId);
        insertAccount(teacherId, "m9-teacher-" + teacherId, TEACHER_TYPE);
        insertAccount(studentId, "m9-student-" + studentId, STUDENT_TYPE);
        insertAccount(classmateId, "m9-classmate-" + classmateId, STUDENT_TYPE);
        insertAccount(outsiderId, "m9-outsider-" + outsiderId, STUDENT_TYPE);
        jdbc.update("""
                INSERT INTO m2_course.courses (id, school_id, name, created_by, status)
                VALUES (?, ?, ?, ?, 'active')
                """, courseId, schoolId, "M9 IT Course " + courseId, teacherId);
        jdbc.update("""
                INSERT INTO m2_course.course_teachers (id, course_id, account_id, status)
                VALUES (?, ?, ?, 'active')
                """, UUID.randomUUID(), courseId, teacherId);
        jdbc.update("""
                INSERT INTO m2_course.course_students
                    (id, course_id, student_account_id, join_method, status)
                VALUES (?, ?, ?, 'class', 'active')
                """, UUID.randomUUID(), courseId, studentId);
        jdbc.update("""
                INSERT INTO m2_course.course_students
                    (id, course_id, student_account_id, join_method, status)
                VALUES (?, ?, ?, 'class', 'active')
                """, UUID.randomUUID(), courseId, classmateId);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM m9_chat.messages WHERE conversation_id IN "
                + "(SELECT id FROM m9_chat.conversations WHERE school_id = ?)", schoolId);
        jdbc.update("DELETE FROM m9_chat.read_cursors WHERE conversation_id IN "
                + "(SELECT id FROM m9_chat.conversations WHERE school_id = ?)", schoolId);
        jdbc.update("DELETE FROM m9_chat.conversations WHERE school_id = ?", schoolId);
        jdbc.update("DELETE FROM m2_course.course_students WHERE course_id = ?", courseId);
        jdbc.update("DELETE FROM m2_course.course_teachers WHERE course_id = ?", courseId);
        jdbc.update("DELETE FROM m2_course.courses WHERE id = ?", courseId);
        jdbc.update("DELETE FROM m1_auth.accounts WHERE school_id = ?", schoolId);
        jdbc.update("DELETE FROM m1_auth.schools WHERE id = ?", schoolId);
    }

    @Test
    void studentContactsAndConversationFlow() {
        CurrentUser student = new CurrentUser(
                new AccountId(studentId), new SchoolId(schoolId), AccountType.STUDENT);
        CurrentUser teacher = new CurrentUser(
                new AccountId(teacherId), new SchoolId(schoolId), AccountType.TEACHER);

        List<ChatContactView> contacts = chat.listContacts(student, null, 100).items();
        assertThat(contacts).extracting(ChatContactView::username)
                .anyMatch(name -> name.startsWith("m9-teacher-"))
                .anyMatch(name -> name.startsWith("m9-classmate-"))
                .noneMatch(name -> name.startsWith("m9-outsider-"));

        var opened = chat.openConversation(student, teacherId);
        assertThat(opened.created()).isTrue();
        assertThat(opened.conversation().peer().accountId()).isEqualTo(teacherId);
        assertThat(opened.conversation().courseName()).isEqualTo("M9 IT Course " + courseId);

        ChatMessageView sent = chat.sendMessage(
                student, opened.conversation().id(), "  你好老师  ", "it-client-1");
        assertThat(sent.body()).isEqualTo("你好老师");

        ChatThreadView thread = chat.listMessages(
                teacher, opened.conversation().id(), null, 50);
        assertThat(thread.items()).hasSize(1);
        assertThat(thread.items().getFirst().body()).isEqualTo("你好老师");
        assertThat(chat.messageUnread(teacher)).isEqualTo(1);

        var again = chat.openConversation(student, teacherId);
        assertThat(again.created()).isFalse();
        assertThat(again.conversation().id()).isEqualTo(opened.conversation().id());
    }

    private void insertAccount(UUID id, String username, UUID type) {
        jdbc.update("""
                INSERT INTO m1_auth.accounts
                    (id, username, password_hash, account_type_id, school_id)
                VALUES (?, ?, 'not-a-real-hash', ?, ?)
                """, id, username, type, schoolId);
    }
}
