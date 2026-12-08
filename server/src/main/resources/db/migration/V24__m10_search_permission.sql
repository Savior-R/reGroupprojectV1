-- M10 全局搜索：学生 / 教师可用；管理员不授予 search:use。
INSERT INTO m1_auth.api_permissions (code, name, module, protocol, method, path_pattern, description)
VALUES ('search:use', 'M10 search:use', 'M10', 'REST', 'GET', '/api/v1/search', 'search:use')
ON CONFLICT DO NOTHING;

INSERT INTO m1_auth.account_type_permissions (account_type_id, permission_id)
SELECT at.id, p.id
FROM m1_auth.account_types at
JOIN m1_auth.api_permissions p ON p.description = 'search:use'
WHERE at.code IN ('student', 'teacher')
ON CONFLICT DO NOTHING;
