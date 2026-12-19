# 2026-12-19 系统管理员只读审计与旧日志口径清理

## 1. 背景

答辩前核对“操作日志在哪里看”时确认：日志中心（`/system/logs`）展示 Loki 运行日志；登录审计、课程审计、课堂事件保存在业务库审计表中，此前系统管理员无法在界面查看。用户批准新增只读审计查看能力，并要求同步更新旧文档中的 `/admin/logs`、`admin.a` 日志口径。

## 2. 本次实现（M1 / Foundation）

### 2.1 后端

- 迁移 `V30__m1_system_audit_permission.sql`：新增权限 `system:audit`，仅授予 `system_admin`。
- 接口 `GET /api/v1/system/audit`（`SystemAuditController` → `SystemAuditService` → `JdbcSystemAuditQuery`）：
  - `category=login|course|classroom` 必填；可选 `from` / `to`（ISO-8601 Instant）、`keyword`（≤200 字符）、`limit`（默认 100，范围 1—500）。
  - 只读查询既有审计表：`m1_auth.auth_login_events`、`m2_course.course_audit_logs`、`m3_classroom.events`（跨 schema SELECT，不写业务表，不修改 M2 / M3 代码）。
  - 返回统一结构 `generated_at / category / limit / entries[]`，每条含 `id / category / occurred_at / actor / action / summary / detail`；不返回 token、验证码、密码等敏感字段。
  - 登录、课程、课堂事件均生成中文摘要；课堂事件解析 `payload` 并附会话、学生、类型等上下文。
  - 未登录 401；非系统管理员 403；非法参数 400 `INVALID_ARGUMENT`。
- Demo 种子 `V904__demo_course_audit_seed.sql`：幂等补充 5 条课程审计演示数据（原 `course_audit_logs` 为空）。

### 2.2 前端

- 新增 `frontend/src/api/systemAudit.ts`、`frontend/src/views/system/AuditView.vue`：三个页签（登录审计 / 课程审计 / 课堂事件）、时间范围、关键字、刷新、结果表与详情抽屉（含 payload JSON）。
- `router.ts` 新增 `/system/audit`（`requiresAuth` + `systemAdminOnly`，标题「审计日志」）；`AppShell.vue` 系统管理员导航增加「审计日志」。
- 说明：`router.ts` / `AppShell.vue` 属前端共享层（Score/QA Owner），按此前约定由 M1 在缺位期间代为实现，归属不变，待追认。

### 2.3 契约与文档

- 先更新契约文档：`02-API与实时协议.md`（权限 `system:audit`、接口行）、`12-数据库设计.md`（V30）、`16-日志与可观测.md`（新增 §12 管理员只读审计视图）、`20-系统管理员与数据大屏.md`（权限、§3.3 API、路由、导航）。
- 清理旧日志口径：`docs/答辩演示流程.html`、`docs/日志功能说明.html`、`docs/答辩讲解讲稿.md`、`docs/答辩讲解字幕.srt` 中 `/admin/logs` → `/system/logs`、`/api/v1/admin/logs` → `/api/v1/system/logs`、`AdminLogController` → `SystemLogController`、`admin:logs` → `system:logs`、`views/admin/*` → `views/system/*`、`adminOnly` → `systemAdminOnly`；日志中心演示账号改为 `sysadmin`（系统管理员），`admin.a` 仅保留学校管理场景。

## 3. 验证

| 项 | 命令 / 方式 | 结果 |
|---|---|---|
| 后端 UT | `SystemAuditServiceTest` | 3 tests 通过 |
| 后端 IT | `SystemAuditIT`（真实 PostgreSQL + MockMvc） | 6 tests 通过 |
| 前端定向 UT | `systemAudit.spec.ts`、`AuditView.spec.ts`、`router.spec.ts` | 3 files / 19 tests 通过 |
| 前端类型检查与构建 | `vue-tsc --noEmit` + `npm run build` | 通过 |
| Demo 迁移 | app 重建后 Flyway `shijiangtai_demo` | V30、V904 均 success |
| 运行态 API | `sysadmin` 登录后查询三类审计 | 均 200 且有数据；`category=bad` 400；`admin.a` 403；匿名 401；`/api/v1/system/logs` 仍 200 |
| 前端路由 | Vite `GET /system/audit` | HTTP 200 |

说明：后端定向测试首次运行因 JaCoCo 退出转储在本机 Windows 绑定卷上极慢而中断；改为临时关闭 JaCoCo 代理重跑后 `BUILD SUCCESSFUL`（4m17s），临时 Gradle init 脚本已删除，未改仓库构建配置。

## 4. 跨模块与授权

- 用户明确批准“按照这个加一个”，并在后续指令中要求加快完成。
- 后端改动全部位于 M1 / Foundation 归属路径；契约文档同步更新；共享路由与布局文件按既有代为实现约定修改，归属不变。
- 未修改 `m2course` / `m3classroom` / `m4eval` / `m5question` / `m6training` / `m7teacher` 业务代码。
