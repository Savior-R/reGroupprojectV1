-- V904（仅 demo profile）：课程元数据审计演示数据，供系统管理员「审计日志」页
-- 课程审计页签展示。只在学校 A 的既有演示课程存在时写入；固定 UUID 保证幂等。
-- 生产环境不加载 db/demo，不会执行本迁移。

INSERT INTO m2_course.course_audit_logs
    (id, course_id, actor_account_id, action, summary, created_at)
SELECT '91000000-0000-0000-0000-000000000001',
       '40000000-0000-0000-0000-000000000101',
       '20000000-0000-0000-0000-000000000011',
       'COURSE_CREATED',
       '创建课程「语文教学论」',
       '2026-12-01 08:10:00+00'
WHERE EXISTS (SELECT 1 FROM m2_course.courses WHERE id = '40000000-0000-0000-0000-000000000101')
ON CONFLICT (id) DO NOTHING;

INSERT INTO m2_course.course_audit_logs
    (id, course_id, actor_account_id, action, summary, created_at)
SELECT '91000000-0000-0000-0000-000000000002',
       '40000000-0000-0000-0000-000000000101',
       '20000000-0000-0000-0000-000000000001',
       'TEACHER_ADDED',
       '老师组新增 teacher.a2',
       '2026-12-02 09:30:00+00'
WHERE EXISTS (SELECT 1 FROM m2_course.courses WHERE id = '40000000-0000-0000-0000-000000000101')
ON CONFLICT (id) DO NOTHING;

INSERT INTO m2_course.course_audit_logs
    (id, course_id, actor_account_id, action, summary, created_at)
SELECT '91000000-0000-0000-0000-000000000003',
       '40000000-0000-0000-0000-000000000101',
       '20000000-0000-0000-0000-000000000011',
       'COURSE_UPDATED',
       '修改课程结束日期',
       '2026-12-05 03:20:00+00'
WHERE EXISTS (SELECT 1 FROM m2_course.courses WHERE id = '40000000-0000-0000-0000-000000000101')
ON CONFLICT (id) DO NOTHING;

INSERT INTO m2_course.course_audit_logs
    (id, course_id, actor_account_id, action, summary, created_at)
SELECT '91000000-0000-0000-0000-000000000004',
       '40000000-0000-0000-0000-000000000103',
       '20000000-0000-0000-0000-000000000011',
       'COURSE_CREATED',
       '创建课程「英语教学论」',
       '2026-12-01 08:15:00+00'
WHERE EXISTS (SELECT 1 FROM m2_course.courses WHERE id = '40000000-0000-0000-0000-000000000103')
ON CONFLICT (id) DO NOTHING;

INSERT INTO m2_course.course_audit_logs
    (id, course_id, actor_account_id, action, summary, created_at)
SELECT '91000000-0000-0000-0000-000000000005',
       '40000000-0000-0000-0000-000000000103',
       '20000000-0000-0000-0000-000000000001',
       'TEACHER_ADDED',
       '老师组新增 teacher.a2',
       '2026-12-03 06:40:00+00'
WHERE EXISTS (SELECT 1 FROM m2_course.courses WHERE id = '40000000-0000-0000-0000-000000000103')
ON CONFLICT (id) DO NOTHING;
