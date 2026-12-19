-- 后加入课程的在课学生补分配该课程当前已发布（published）的任务。
-- 规则变更：2026-12-19 起，后续加入的学生在加入时自动获得课程已发布任务；
-- 已关闭 / 已删除任务不补分配。见 docs/requirements/M3-虚拟课堂与录制.md / 05C。
INSERT INTO m3_classroom.task_assignments
    (id, task_id, student_account_id, class_id_snapshot, assigned_at, status)
SELECT gen_random_uuid(),
       t.id,
       cs.student_account_id,
       sp.class_id,
       now(),
       'assigned'
FROM m3_classroom.tasks t
JOIN m2_course.course_students cs
  ON cs.course_id = t.course_id
 AND cs.status = 'active'
LEFT JOIN m1_auth.student_profiles sp
  ON sp.account_id = cs.student_account_id
WHERE t.status = 'published'
ON CONFLICT (task_id, student_account_id) DO NOTHING;
