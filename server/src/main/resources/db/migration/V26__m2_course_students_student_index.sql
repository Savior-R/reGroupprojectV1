-- 学生「我的课程」按 student_account_id 过滤；避免在 course_students 上做全表扫描。
CREATE INDEX IF NOT EXISTS idx_course_students_student
  ON m2_course.course_students (student_account_id, status);
