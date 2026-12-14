-- 日志中心：仅管理员可查询运行日志（02 §3.1、16 §11）。
INSERT INTO m1_auth.api_permissions (code, name, module, protocol, method, path_pattern, description)
VALUES ('admin:logs', 'M1 查看运行日志', 'M1', 'REST', 'GET',
        '/api/v1/admin/logs', 'admin:logs')
ON CONFLICT (code) DO NOTHING;

INSERT INTO m1_auth.account_type_permissions (account_type_id, permission_id)
SELECT at.id, p.id
FROM m1_auth.account_types at
JOIN m1_auth.api_permissions p ON p.code = 'admin:logs'
WHERE at.code = 'admin'
ON CONFLICT DO NOTHING;
