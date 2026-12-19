-- V27: 管理员拆分为「学校管理员」与「系统管理员」；日志中心迁移到系统管理。
--
-- 1. 既有 role code = admin 保持语义不变（学校维度：本校账号与数据），仅显示名改为学校管理员；
--    新增 account_types.code = system_admin（系统管理员，平台级、无 school_id）。
-- 2. 新增系统管理员接口权限：
--      - system:logs      GET /api/v1/system/logs（从 /api/v1/admin/logs 迁出）
--      - system:dashboard GET /api/v1/system/dashboard/overview
--    删除旧 admin:logs 权限及 admin 角色映射；系统管理员保留登录 / 本人安全接口权限
--    （login / auth:self），不继承任何 admin:* 或学校业务权限。
-- 3. 初始唯一系统管理员账号写入数据库（用户名 sysadmin，初始密码 Demo1234!，
--    BCrypt cost 12 与 demo 种子一致）；本期不提供系统管理员增删改查接口。

UPDATE m1_auth.account_types
SET name = '学校管理员', updated_at = now()
WHERE code = 'admin';

INSERT INTO m1_auth.account_types (id, code, name)
VALUES ('00000000-0000-0000-0000-000000000104', 'system_admin', '系统管理员')
ON CONFLICT (code) DO NOTHING;

-- 迁移日志中心权限：先移除旧 admin:logs 的角色映射，再删除旧权限行。
DELETE FROM m1_auth.account_type_permissions
WHERE permission_id IN (
    SELECT id FROM m1_auth.api_permissions WHERE code = 'admin:logs' OR description = 'admin:logs'
);
DELETE FROM m1_auth.api_permissions
WHERE code = 'admin:logs' OR description = 'admin:logs';

INSERT INTO m1_auth.api_permissions (code, name, module, protocol, method, path_pattern, description)
VALUES
    ('system:logs', 'M1 查看系统运行日志', 'M1', 'REST', 'GET',
     '/api/v1/system/logs', 'system:logs'),
    ('system:dashboard', 'M1 查看系统数据大屏', 'M1', 'REST', 'GET',
     '/api/v1/system/dashboard/overview', 'system:dashboard')
ON CONFLICT DO NOTHING;

-- 系统管理员仅拥有系统接口与本人登录 / 安全接口；不含 admin:* 等学校管理权限。
INSERT INTO m1_auth.account_type_permissions (account_type_id, permission_id)
SELECT at.id, p.id
FROM m1_auth.account_types at
JOIN m1_auth.api_permissions p
  ON p.description IN ('system:logs', 'system:dashboard', 'login', 'auth:self')
WHERE at.code = 'system_admin'
ON CONFLICT DO NOTHING;

-- 初始唯一系统管理员账号（无学校归属；账号保存在数据库，本期不提供 CRUD）。
-- 密码 Demo1234!（BCrypt cost 12），仅用于课程演示 / 初始登录；正式环境应修改密码。
INSERT INTO m1_auth.accounts (id, username, password_hash, account_type_id, school_id)
SELECT '20000000-0000-0000-0000-000000000999',
       'sysadmin',
       '$2a$12$hene/ELfxxzi4X2aRNnSyu1a2OmMa6axqPKFNk14y8B.jCS9tuUMK',
       at.id,
       NULL
FROM m1_auth.account_types at
WHERE at.code = 'system_admin'
ON CONFLICT (id) DO NOTHING;

INSERT INTO m1_auth.account_roles (account_id, role_code, granted_by, created_at)
SELECT '20000000-0000-0000-0000-000000000999', 'system_admin', NULL, now()
WHERE EXISTS (
    SELECT 1 FROM m1_auth.accounts
    WHERE id = '20000000-0000-0000-0000-000000000999'
)
ON CONFLICT (account_id, role_code) DO NOTHING;
