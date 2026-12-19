-- V30: 系统管理员只读审计查看权限（登录审计 / 课程审计 / 课堂事件）。
--
-- 只新增接口权限，不新建表；查询复用既有业务审计表：
--   m1_auth.auth_login_events（V13/V15）
--   m2_course.course_audit_logs（V21）
--   m3_classroom.events（V4）
-- 仅系统管理员（system_admin）拥有 system:audit，学校管理员 / 教师 / 学生不可访问。

INSERT INTO m1_auth.api_permissions (code, name, module, protocol, method, path_pattern, description)
VALUES ('system:audit', 'M1 查看系统只读审计', 'M1', 'REST', 'GET',
        '/api/v1/system/audit', 'system:audit')
ON CONFLICT DO NOTHING;

INSERT INTO m1_auth.account_type_permissions (account_type_id, permission_id)
SELECT at.id, p.id
FROM m1_auth.account_types at
JOIN m1_auth.api_permissions p ON p.description = 'system:audit'
WHERE at.code = 'system_admin'
ON CONFLICT DO NOTHING;
