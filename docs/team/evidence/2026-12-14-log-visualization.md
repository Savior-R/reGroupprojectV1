# 2026-12-14 日志可视化（系统内日志中心）

## 范围

- 新增 Loki + Grafana Alloy 容器日志采集（`infra/logging/**`、`docker-compose.yml`）。
- 新增 `GET /api/v1/admin/logs`：按服务 / 级别 / `trace_id` / 关键字 / 时间查询，时间游标加载更早。
- 新增权限 `admin:logs`（V25，仅管理员）。
- 新增前端 `/admin/logs` 日志中心：筛选、5 秒轮询、行详情抽屉、复制 `trace_id`、加载更早。
- 设计：`docs/design/16-日志与可观测.md` §11、`02-API与实时协议.md`、`09-前端设计.md` §6.7。

## 验证

### 已执行

| 项目 | 命令 | 结果 |
|---|---|---|
| 后端可观测性单元测试 | `gradle test --tests 'com.shijiangtai.shared.observability.*'` | 13 / 13 passed（`LogQlBuilderTest` / `LogQueryServiceTest` / `LokiClientTest`） |
| 后端测试编译（含 IT） | `gradle testClasses` | passed |
| 前端 API / 合并工具 | `npm test -- --run src/api/logs.spec.ts src/views/admin/logsMerge.spec.ts` | 5 / 5 passed |
| 前端日志中心页 | `npm test -- --run src/views/admin/LogsView.spec.ts` | 3 / 3 passed |
| 前端全量回归 | `npm test -- --run` | 33 files / 207 tests passed |
| 前端类型检查 + 构建 | `npm run build` | passed |
| Compose YAML 解析 | PyYAML 加载 `docker-compose.yml` | passed；`loki` / `alloy` / `loki-data` / `LOKI_URL` 均存在 |

### 未执行（环境限制）

- `docker compose config --quiet`：本机没有 Docker CLI。
- `AdminLogIT`：本机没有 PostgreSQL / Docker，测试类已编译但 `dataSource` 因缺连接串无法创建，未执行。
- Compose 联调（Loki 实际收到 app / postgres 日志、管理员接口 200、教师 403）：未执行。
- 页面手工验收（筛选 / 详情 / 自动刷新 / 加载更早 / Loki 故障态）：未执行。

以上项目需在具备 Docker 的环境按计划 Task 8 Step 1—4 复验。

## 归属

- M1 / Foundation：`infra/logging/**`、`shared/observability/**`、`application.yml`、`V25`、`views/admin/LogsView.vue`、`api/logs.ts`、`app/router.ts` M1 路由。
- Score/QA：`layouts/AppShell.vue` 导航修改由用户在本次任务中授权，归属不变，待追认。
- 未改 M2—M7、Python、Nginx 业务代码。

## 提交

- 分支 `feat/m1-log-center`，提交仅保留在本地，未推送 GitHub。
