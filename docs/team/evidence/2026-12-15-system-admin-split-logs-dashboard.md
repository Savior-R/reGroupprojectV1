# 2026-12-15 管理员拆分、日志中心迁移与系统数据大屏

> 执行人：当前使用者（M1 / Foundation，依用户集成授权跨前端共享层）　日期：2026-12-15　环境：WSL2 / Docker Desktop，PostgreSQL 18.6
> 范围：`server`（M1 / shared / 迁移 V27）、`frontend`（shared router / AppShell / 登录注册 / 安全页 / system 页面）、`docs`、`scripts` 文档
> 设计：[20 系统管理员与数据大屏](../../design/20-系统管理员与数据大屏.md)、`02` / `03` / `09` / `12` / `16`

## 1. 实现摘要

- **管理员拆分（V27）**：`admin` 保留 code 并显示为「学校管理员」；新增 `account_types.code='system_admin'`「系统管理员」；数据库写入唯一初始系统管理员 `sysadmin`（无学校归属，初始密码 `Demo1234!`，BCrypt cost 12），不开放注册与管理员 CRUD；公开注册 / OAuth 引导注册传 `system_admin` 返回 400 `VALIDATION_ERROR`。
- **权限与隔离**：删除 V25 `admin:logs` 及其映射；新增 `system:logs`（`GET /api/v1/system/logs`）与 `system:dashboard`（`GET /api/v1/system/dashboard/overview`），仅授予 `system_admin`；系统管理员另保留 `login` / `auth:self`。`SecurityConfig` 将 `/api/v1/system/**` 接入 `PermissionAuthorizationManager`，并拒绝仅拥有 `system_admin` 的账号访问其余 `/api/v1/**` 学校业务接口（403）。
- **日志中心迁移**：后端 `AdminLogController` → `SystemLogController`，路径 `/api/v1/system/logs`；前端 `views/admin/LogsView.vue` 及 `logsMerge` / 测试迁至 `views/system/`，请求 `/system/logs`，路由 `/system/logs`（`systemAdminOnly`）；旧 `/admin/logs` 重定向 `/system/logs`（学校管理员最终 403）；AppShell 学校管理员导航移除日志中心，系统管理员导航为「数据大屏 / 日志中心」。
- **系统数据大屏**：新增 `m1auth` 只读聚合（`SystemDashboardController` / `SystemDashboardService` / `JdbcSystemDashboardQuery` / `SystemDashboardView`），支持 `days`（默认 7，1—90）与跨校聚合统计 / 按日趋势 / 学校 Top 5；前端 `views/system/DashboardView.vue` 使用 ECharts 5.6（按需引入）、全屏深色主题、7 / 30 天切换、10 秒轮询、全屏 API、错误条与重试；仅系统管理员路由可见。
- **前端角色同步**：`api/jwt.ts` / `api/auth.ts` / `types/api.ts` 增加 `system_admin`；`homeFor` 系统管理员 → `/system/dashboard`；路由守卫新增 `systemAdminOnly`；登录页演示快捷入口新增 `sysadmin`，`admin.a` 文案改为学校管理员；注册 / OAuth 引导注册页只提供学生 / 教师 / 学校管理员；账号安全页返回目标与角色标签更新；系统管理员隐藏搜索 / 消息 / 通知入口且 AppShell 不建立消息连接。
- **demo 迁移**：`docker-compose.yml` 的 `flyway-demo` 增加 `-outOfOrder=true`（与 `application-demo.yml` 的 `out-of-order: true` 对齐），支持既有 V900+ demo 库应用 V27。

## 2. 验证记录

| 项目 | 命令 / 方式 | 结果 |
|---|---|---|
| 后端定向 UT / IT | `docker compose --profile test run --rm test gradle test --tests 'com.shijiangtai.m1auth.application.SystemDashboardServiceTest' --tests 'com.shijiangtai.shared.observability.SystemLogControllerTest' --tests 'com.shijiangtai.m1auth.api.SystemAdminIT' --tests 'com.shijiangtai.shared.observability.SystemLogIT'` | **17 / 17 passed**（`BUILD SUCCESSFUL`） |
| 后端全量回归 | `docker compose --profile test run --rm test` | **1435 tests / 0 failed / 0 errors / 6 skipped**（212 test classes，`BUILD SUCCESSFUL`，5m49s） |
| `SystemAdminIT` 覆盖 | 种子系统管理员登录 / `/auth/me` / 安全事件；禁止注册 `system_admin`；大屏 7 / 30 天结构与 `system_admins=1`；`days=0` → 400 `INVALID_ARGUMENT`、`days=abc` → 400 `VALIDATION_ERROR`；系统管理员访问 `/admin/**` 与 `/courses` 403；学校管理员 / 教师 / 学生访问 `/system/**` 403 | 通过 |
| `SystemLogIT` 覆盖 | 系统管理员查询日志 snake_case 字段；学校管理员 / 教师 / 学生 / 旧 `/admin/logs` 403；未登录 401；非法 service 400；Loki 503 / 502 映射 | 通过 |
| 迁移 V27（test 库） | 测试上下文 Flyway 自动迁移 `shijiangtai_test` | 成功（history 记录 version 27） |
| 迁移 V27（demo 库） | `docker compose --profile demo run --rm flyway-demo` | 成功（out-of-order，applied 1 migration） |
| 前端全量测试 | `npm test -- --run` | **37 files / 217 tests passed** |
| 前端构建 | `npm run build` | 通过（`DashboardView` chunk 527.5 kB / gzip 176 kB，Vite 大 chunk 提示） |
| Compose 配置 | `docker compose -f docker-compose.yml config -q` | 通过 |

未执行：真实浏览器手工验收（登录 `sysadmin` 查看深色大屏 / 全屏 / 轮询、日志中心页面）与 E2E；大屏数据在当前 demo 库上由后端 IT 结构断言覆盖。

## 3. 说明与归属

- 改动文件：`server/src/main/java/com/shijiangtai/shared/application/AccountType.java`、`shared/infrastructure/security/SecurityConfig.java`、`shared/observability/SystemLogController.java`（由 `AdminLogController` 重命名）、`m1auth`（`AuthApplicationService`、`M1Principal`、`SystemDashboard*`、`JdbcSystemDashboardQuery`）、`server/src/main/resources/db/migration/V27__m1_system_admin_split.sql`、`docker-compose.yml`（`flyway-demo` outOfOrder）、后端测试（`SystemAdminIT` / `SystemLogIT` / `SystemLogControllerTest` / `SystemDashboardServiceTest`，删除旧 `AdminLog*` 测试）。
- 前端：`api/jwt.ts`、`api/auth.ts`、`api/logs.ts`、`api/systemDashboard.ts`、`app/router.ts`、`layouts/AppShell.vue`、`views/system/**`、`views/admin/SecurityView.vue`、`views/auth/LoginView.vue` / `RegisterView.vue` / `OAuthRegisterView.vue`、`views/course/CourseListPage.vue`（角色标签映射）、`types/api.ts`、`package.json` / `package-lock.json`（echarts 5.6.0）及测试。
- 文档：新增 `docs/design/20-系统管理员与数据大屏.md`；同步 `01` / `02` / `03` / `09` / `12` / `16`、`docs/design/README.md`、M1 需求、`scripts/README.md`、`docs/team/02` 看板。
- 归属：M1 / Foundation 路径（`m1auth/**`、`shared/**`、`application*.yml`、`docker-compose.yml`、迁移、M1 文档）直接实施；前端共享层（`router.ts`、`AppShell.vue`、`layouts/**`）与 `views/auth`、`views/admin`、`views/course` 属 Score/QA / 对应模块，依用户 2026-11-16 全局集成授权修改，归属不变、待对应 owner 追认；未修改任何学校业务模块（M2—M7）后端逻辑或业务表结构，也未修改既有业务契约（仅新增系统管理契约并先更新 `02` / 设计文档）。
