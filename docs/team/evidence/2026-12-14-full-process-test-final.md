# 2026-12-14 全流程测试报告（最终复跑，架构 Owner）

> 执行人：架构 Owner　日期：2026-12-14　环境：WSL2 / Docker Desktop
> 范围：后端 UT/IT、前端组件与构建、M1 Playwright E2E、M1 认证负载、Python AI mock 测试
> 过程记录：[2026-12-14 全流程测试与补测报告](2026-12-14-full-process-test.md)（含首轮结果、M5/M6/M7 两轮补测明细与修复记录）
> E2E 补齐：[2026-12-14 E2E 测试报告总结](2026-12-14-e2e-completion.md)（10 spec / 15 tests，两轮 15/15）
> 关联：[测试与验收](../../design/10-测试与验收.md)、[模块进度看板](../02-进度看板.md)

## 0. 工具替代声明（先读）

本轮**没有执行 LoadRunner，也没有执行 Diffblue Cover**，报告中的任何数字都不来自这两个工具。

| 要求工具 | 实际使用 | 等价程度 | 说明 |
|---|---|---|---|
| LoadRunner | Locust 2.32.5 | 部分等价 | 覆盖 HTTP 并发负载、成功率、p50/p95/p99、CSV/HTML 报告；不含 VuGen 协议录制、Controller SLA 编排、LoadRunner Cloud。 |
| Diffblue Cover | JUnit 5 + JaCoCo | 部分等价 | 覆盖现有测试执行与行/分支覆盖率；**不包含 Diffblue 自动生成测试能力**，EvoSuite 未执行。 |

本机（WSL 与 Windows 侧）未安装这两个商业工具，且无可用 license；未伪造其运行结果。若后续在授权环境执行，可复用本报告的场景与判定口径。

## 1. 结论摘要

| 层级 | 工具 | 结果 | 耗时 | 证据 |
|---|---|---|---|---|
| 后端 UT/IT | JUnit 5 + JaCoCo（Diffblue Cover 替代） | **1405 tests / 0 failed / 6 skipped**；行覆盖 **77.9%**，分支覆盖 **64.4%** | 4m33s（强制重跑全量） | [backend-test-summary.json](2026-12-14-full-process-test-final/backend-test-summary.json)、[jacoco-summary.json](2026-12-14-full-process-test-final/jacoco-summary.json) |
| 前端组件 | Vitest 5.1.0 | **31 files / 202 tests passed** | 20.30s | [vitest.log](2026-12-14-full-process-test-final/vitest.log)、[vitest-results.json](2026-12-14-full-process-test-final/vitest-results.json) |
| 前端构建 | vue-tsc + Vite 8.2.2 | **通过**；主 chunk 913 kB 告警 | 5.54s | [frontend-build.log](2026-12-14-full-process-test-final/frontend-build.log) |
| E2E | Playwright 1.65.1 | **15 / 15 passed**（10 spec，两轮完整套件） | 24.7s / 25.5s / 25.3s | [E2E 测试报告总结](2026-12-14-e2e-completion.md)、[最终日志](2026-12-14-e2e-completion/playwright-e2e-final-run1.log) |
| 性能 | Locust 2.32.5（LoadRunner 替代） | 50u：2119 请求、**0 失败**、35.8 req/s；登录 p95 790 ms，未达 300 ms 基线 | 60s | [stats](2026-12-14-full-process-test-final/locust-auth-50u_stats.csv)、[HTML](2026-12-14-full-process-test-final/locust-auth-50u.html) |
| Python AI | pytest（Python 3.12 容器，排除 `.env`） | **116 tests / 0 failed / 4 skipped** | — | [ai-pytest.xml](2026-12-14-full-process-test-final/ai-pytest.xml)、[ai-pytest.log](2026-12-14-full-process-test-final/ai-pytest.log) |

**总体判断：**

- 未发现 Blocker / Critical 级产品缺陷；后端、前端、E2E、AI mock 测试均无失败。
- 发现 2 项 Major 待办：**F-01** M1 认证负载未达仓库性能基线；**F-05** AI 测试会读取本地 `ai/.env`，存在测试隔离/误连真实 provider 风险。
- 覆盖率缺口已关闭：**F-02**（M5/M6/M7 domain gate）与 **F-10**（M6/M7 application）均关闭；后端整体行覆盖由 65.4% 提升至 **77.9%**。
- 测试基础设施问题已修复：全量测试 PostgreSQL 连接耗尽（Hikari 池 4）；M1-T08 E2E 选择器漂移；新增 JaCoCo 覆盖率报告。
- E2E 后续补齐：10 个 spec / 15 个用例连续两轮 15/15 通过，覆盖 M1/M2/M3/M5/M6/M7/M9 与跨校隔离主干；发现 F-11（M3 REST start 训练会话 NPE）与 F-12（M5 题库首次并发懒初始化 500），详见 [E2E 报告](2026-12-14-e2e-completion.md)。
- 6 个 M3 教师意图模型测试因缺少 baseline model artifact 被 skip，属于已知覆盖缺口。

## 2. 环境与数据

| 项 | 值 |
|---|---|
| 主机 | WSL2 Linux 6.18，32 vCPU，Docker 可见内存 7.9 GB |
| Docker | 29.6.2（Docker Desktop；WSL CLI 通过 proxy socket / Windows CLI + UNC 挂载执行） |
| 后端 | Spring Boot 4.1.2 / Java 21，镜像 `shijiangtai-app:latest` |
| 数据库 | `postgres:18-alpine`；`shijiangtai_test`（后端 IT）、`shijiangtai_e2e`（E2E） |
| 缓存 / 存储 | `redis:8-alpine`；MinIO 未参与本轮 M1 路径 |
| 后端 profile | `test`（Mock 邮件/微信，真实 PostgreSQL） |
| E2E | Playwright `v1.65.1-noble` 容器（Chromium 1255）；宿主缺 `libnspr4.so`，容器化运行 |
| 压测 | `locustio/locust:2.32.5` |
| Python AI | `python:3.12-slim` 容器；使用排除 `ai/.env` 的副本 |
| E2E 账号 | `E2E未建校管理员` / `E2E建校管理员` / `E2E教师甲` / `E2E学生甲`，密码 `Passw0rd!23`（仅测试库） |

## 3. 后端测试（JUnit 5 + JaCoCo）

### 3.1 命令与结果

```bash
docker compose --profile test run --rm test
# 本轮等价执行（Docker Desktop WSL 环境下）：
#   gradle test --rerun-tasks --no-daemon
# 报告：
#   server/build/reports/tests/test/index.html
#   server/build/reports/jacoco/test/html/index.html
```

- 结果：**205 个测试套件文件，1405 个测试，0 failures / 0 errors / 6 skipped**。
- 强制重跑全量：`BUILD SUCCESSFUL in 4m 33s`（6 tasks executed）。

| 模块 | 测试数 |
|---|---:|
| m3classroom | 713 |
| m6training | 183 |
| m4eval | 124 |
| m7teacher | 105 |
| m1auth | 102 |
| m2course | 64 |
| m5question | 60 |
| m10search | 36 |
| shared | 10 |
| m9chat | 7 |
| ServerApplicationTests | 1 |
| **合计** | **1405** |

### 3.2 覆盖率（最终）

整体：行覆盖 **17056 / 21908 = 77.9%**；分支覆盖 **4800 / 7458 = 64.4%**。

| 模块 | 行覆盖（模块） | 分支覆盖 | domain 包行覆盖 | application 行覆盖 | 核心领域 ≥70% 判定 |
|---|---:|---:|---:|---:|---|
| M1 | 75.0% | 47.7% | 84.7% | 75.8% | ✅ |
| M2 | 87.7% | 69.0% | 83.8% | 84.6% | ✅ |
| M3 | 85.6% | 68.8% | 93.4% | 88.3% | ✅ |
| M4 | 79.8% | 66.4% | 89.6% | 88.0% | ✅ |
| M5 | 64.7% | 62.1% | 99.3% | 97.2% | ✅ |
| M6 | 70.1% | 72.3% | 99.4% | 97.0% | ✅ |
| M7 | 68.5% | 66.5% | 96.2% | 93.4% | ✅ |
| M9 | 53.7% | 32.3% | 64.6% | 56.7% | 不在 M1—M7 gate 内 |
| M10 | 63.5% | 50.3% | 95.8% | 85.6% | 不在 M1—M7 gate 内 |
| shared | 89.1% | 58.0% | 97.1% | 100.0% | — |

> 口径：模块行/分支覆盖包含 api、application、infrastructure 等全部主代码；`domain` 列按 `com/shijiangtai/<module>/domain` 聚合，作为 `10 §10` “核心领域行覆盖 ≥70%” 的代理指标。M7 模块整体 68.5% 距 70% 仅差 1.5 pp，剩余主要在 infrastructure / API 适配器；核心领域与 application 均达标。

### 3.3 M5/M6/M7 两轮补测结果

两轮共新增 **38 个测试文件、315 个测试方法**（M5 56、M6 171、M7 88），测试文件归对应模块 owner，由架构 Owner 补测，**待模块 owner 追认**；未修改生产代码。

| 模块 | 首次基线 | 两轮补测后 | 变化 |
|---|---:|---:|---:|
| 整体行覆盖 | 65.4% | **77.9%** | +12.5 pp |
| 整体分支覆盖 | 51.3% | **64.4%** | +13.1 pp |
| M5 domain | 28.5% | **99.3%** | +70.8 pp |
| M5 application | 12.9% | **97.2%** | +84.3 pp |
| M6 domain | 38.6% | **99.4%** | +60.8 pp |
| M6 application | 13.2% | **97.0%** | +83.8 pp |
| M7 domain | 67.1% | **96.2%** | +29.1 pp |
| M7 application | 8.8% | **93.4%** | +84.6 pp |
| 测试总数 | 1090 | **1405** | +315 |

### 3.4 跳过项与修复记录

- 6 个测试被 skip：`M3ConfigTeacherIntentTest`（4 条）与 `LinearTeacherIntentModelArtifactTest`（2 条），原因均为 `baseline model artifact not generated`。
- 全量测试连接耗尽：`server/src/main/resources/application-test.yml` 限制 Hikari `maximum-pool-size: 4`，避免 PostgreSQL `max_connections=100` 被打满。
- M1-T08 E2E 选择器维护（见 §5）；`server/build.gradle.kts` 增加 JaCoCo 插件与报告任务。

## 4. 前端单元测试与构建

```bash
cd frontend
npx vitest run
npm run build
```

- Vitest：**31 files / 202 tests passed**，20.30s。
- 构建：`vue-tsc -b && vite build` 通过，5.54s。
- 告警：主 chunk `index-D3Nk1CeJ.js` 913.01 kB（gzip 288.93 kB）超过 Vite 500 kB 提示；不影响正确性，可继续做路由级代码分割。

## 5. E2E（Playwright）

```bash
docker exec -e E2E_API_URL=http://shijiangtai-e2e-app:8080 \
  -e E2E_BASE_URL=http://localhost:5173 \
  e2e-runner npx playwright test --config e2e/playwright.config.ts
```

结果：**15 / 15 passed**（10 个 spec；完整套件连续两轮 15 passed：25.5s / 25.3s；首轮 24.7s）。补齐详情见 [2026-12-14 E2E 测试报告总结](2026-12-14-e2e-completion.md)。

| 文件 / 场景 | 用例数 | 结果 |
|---|---:|---|
| `m1-t08` / `m1-t09` / `m1-t10`（M1-T08 / T09 / T10） | 7 | ✅ |
| `m1-m2-admin-course`（E2E-04 管理员组织 + M2 课程 / 归档） | 2 | ✅ |
| `m2-m3-task-flow`（E2E-01 课程任务与会话生命周期） | 1 | ✅ |
| `m5-m3-interview`（M5 题库 + 面试任务快照） | 1 | ✅ |
| `m6-training-flow`（E2E-03 训练模板与会话闭环） | 1 | ✅ |
| `m7-grading-read`（M7 配置 / 名册 / 统计 / 导出） | 1 | ✅ |
| `m9-chat-flow`（M9 消息与通知） | 1 | ✅ |
| `e2e-06-cross-school`（E2E-06 跨校隔离） | 1 | ✅ |
| **合计** | **15** | **✅** |

> 说明：E2E 后端采用 `docker` profile（启用 M3 JDBC 跨模块适配器）并覆盖为内存存储 / Mock 外部服务；E2E-01/02/03/05 的录制字节、提交、M4 评测与训练记录选中路径仍未覆盖（见 E2E 报告）。E2E 测试文件归 Score/QA Owner，本轮由架构 Owner 补齐，待追认。

**测试维护说明：** 当前 AppShell 使用 `.account__name` + 账号菜单「账号与安全」；`m1-t08-account-readonly.spec.ts` 已更新为当前 DOM/角色选择器。该文件属 **Score/QA Owner**，待其追认。未修改前端业务实现。

## 6. 性能测试（Locust，替代 LoadRunner）

### 6.1 场景

沿用 `perf/locustfile.py` 的 M1 认证混合场景（登录成功/失败、`/auth/me`、公开学校选项），按 50u×60s 与 10u×30s 两档执行。

### 6.2 最终结果

| 场景 | 请求数 | 失败 | RPS | 登录 p50 / p95 | `/auth/me` p50 / p95 | 公开接口 p95 | 聚合 p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 50 用户，5/s 爬坡，60s | 2119 | 0 | 35.78 | 540 / 790 ms | 13 / 270 ms | 230 ms | 720 ms |
| 10 用户，2/s 爬坡，30s（基线） | 228 | 0 | 7.79 | 510 / 530 ms | 8 / 10 ms | 10 ms | 530 ms |

- 登录成功率：**100%**；`/auth/me` 成功率：**100%**；无 5xx。
- 50u 登录 p99 900 ms；10u 登录 p99 550 ms。

### 6.3 与仓库基线对比

`perf/README.md` 建议基线：登录成功率 ≥99%；`/auth/me` 成功率 ≥99.9%；登录 p95 ≤300 ms；`/auth/me` p95 ≤100 ms。

| 指标 | 基线 | 10u | 50u | 判定 |
|---|---:|---:|---:|---|
| 登录成功率 | ≥99% | 100% | 100% | ✅ |
| `/auth/me` 成功率 | ≥99.9% | 100% | 100% | ✅ |
| 登录 p95 | ≤300 ms | 530 ms | 790 ms | ❌ |
| `/auth/me` p95 | ≤100 ms | 10 ms | 270 ms | 10u ✅；50u ❌ |
| 5xx | 0 | 0 | 0 | ✅ |

### 6.4 资源与根因

- 应用容器 CPU：834% → 978% → 996% → 749% → **1021%** → 953%（峰值约 10.2 核）；内存 553–605 MiB。
- Locust 容器：CPU 5.6–9.3%，内存约 46–49 MiB。
- 根因：登录使用 BCrypt cost 12（`M1-T02`），单次校验约 0.5–0.6 s；10u 时登录 p95 仍为 530 ms，说明 **300 ms 基线在本机单实例 + BCrypt cost 12 下本身不可达**；50u 时登录 CPU 饱和，`/auth/me` p95 从 10 ms 抬到 270 ms。
- 建议：复核 300 ms 基线或评估 BCrypt cost 安全策略；若保留基线，需为认证路径做容量规划（多副本、独立认证服务、限流/排队）。
- 对比此前两轮 50u 结果（登录 p95 820–890 ms、`/auth/me` p95 290–310 ms），本轮略优但结论一致。

## 7. Python AI 测试

```bash
# 在 python:3.12-slim 容器中，使用排除 ai/.env 的副本
pytest -q -p no:cacheprovider --junitxml=/out/ai-pytest.xml
```

- 结果：**116 tests / 0 failed / 4 skipped**（4 条为真实云 live 测试，默认跳过）。
- 测试隔离问题（F-05）：若直接挂载仓库 `ai/`，本地 `ai/.env` 会让 `test_live_mode_requires_all_provider_keys` 失败并进入 live provider 模式；本轮已用排除 `.env` 的副本运行通过。建议测试 fixture 清空/覆盖 provider key，或让 `Settings` 在测试环境忽略 `.env`。

## 8. 缺陷与风险清单

| ID | 级别 | 发现 | 状态 / 建议 |
|---|---|---|---|
| F-01 | Major | 50u 登录 p95 790 ms、`/auth/me` p95 270 ms，未达 `perf/README.md` 基线；10u 登录 p95 530 ms | 待架构/安全 owner 复核基线或做认证容量规划；不是功能缺陷 |
| F-05 | Major（未修复） | AI 测试读取本地 `ai/.env`，可误用真实 provider key | 测试 fixture 清空 provider 环境变量 / 测试环境忽略 `.env` |
| F-02 | Major（已关闭） | M5/M6/M7 domain 覆盖原低于 70% | 两轮补测后 99.3% / 99.4% / 96.2%，domain gate 关闭 |
| F-10 | Major（已关闭） | M6/M7 application 覆盖原为 29.1% / 38.4% | 第二轮 application 补测后 97.0% / 93.4%，关闭 |
| F-11 | Major（未修复） | M3 REST `POST /api/v1/sessions/{id}/start` 对训练会话（taskId=null）日志 NPE，返回 500 `INTERNAL_ERROR`；WS 主路径 `session.start` 正常 | 建议 `SessionApplicationServiceImpl.start` 日志空安全并补单测；E2E 走 WS 主路径规避 |
| F-12 | Major（未修复） | M5 题库首次并发懒初始化：并行请求在已中止事务执行 `maxSortOrder`，返回 500 `INTERNAL_ERROR` | 建议初始化改为独立事务 / `INSERT ... ON CONFLICT` 后重查；E2E 全局 setup 预热规避 |
| F-03 | Major（已修复） | 全量测试耗尽 PostgreSQL 连接 | `application-test.yml` Hikari 池 4；最终全量 0 failed |
| F-04 | Minor（已修复） | M1-T08 E2E 使用旧 `.app-shell__*` 选择器 | 已改为 `.account__name` + 账号菜单「账号与安全」；待 Score/QA 追认 |
| F-06 | Minor | 6 条 M3 教师意图模型测试因缺少 baseline artifact skip | 生成并提交 baseline artifact，或在 CI 明确该路径不覆盖 |
| F-07 | Minor | 前端主 chunk 913 kB（gzip 289 kB）超过 Vite 500 kB 提示 | 评估路由级代码分割 / 依赖拆包 |
| F-08 | Minor | `ClassroomPage.spec.ts` 曾出现 Vue Router `onBeforeRouteLeave()` warning | 清理测试挂载方式，避免噪声 |
| F-09 | 环境 | WSL 宿主缺 `libnspr4.so`，Playwright 浏览器无法直接启动 | 已用官方 Playwright 容器绕过；CI 可用 `mcr.microsoft.com/playwright` 镜像 |

## 9. 与 `docs/design/10` 测试分层的对应

| 层级 | 本轮是否执行 | 说明 |
|---|---|---|
| UT | ✅ | 后端 JUnit 1405（含 M5/M6/M7 两轮补测 315）、前端 Vitest 202、Python AI 116 |
| IT | ✅ | 后端 `test` profile + 真实 PostgreSQL；M1/M2/M3/M4/M5/M6/M7/M9/M10 等 IT 均通过 |
| 契约 CT | ◐ | 仓库内有 `RecordingWireContractTest` 等契约性测试并随套件通过，但没有独立的契约 fixture runner / 生产方-消费方校验 |
| E2E | ◐ | 10 spec / 15 tests 全绿（M1-T08/T09/T10 + M2/M3/M5/M6/M7/M9/跨校主干）；E2E-01—06 的录制 / 提交 / M4 评测 / 保留期清理路径未执行 |
| 非功能 NFR | ◐ | 执行 M1 认证负载；未执行 3 课堂/20 分钟、M4 90s、上传/回放漂移、ZAP 安全扫描、axe 可访问性、跨浏览器 |

## 10. 变更与归属

- **未修改生产代码 / API / DTO / 错误码 / WebSocket 事件 / 数据库表 / 外键 / 迁移**；无契约变更。
- M5/M6/M7 两轮新增 38 个测试文件、315 个测试方法，归对应模块 owner，**待模块 owner 追认**。
- 先前全流程已落地的测试基础设施：`server/build.gradle.kts` 增加 JaCoCo；`server/src/main/resources/application-test.yml` 测试 profile Hikari 最大池 4；`frontend/e2e/tests/m1-t08-account-readonly.spec.ts` 选择器维护（Score/QA 待追认）。
- 报告与证据：`docs/team/evidence/2026-12-14-full-process-test.md`（详细过程）、本报告、同目录产物；看板与设计文档已同步。

## 11. 复现命令

```bash
# 后端全量 + JaCoCo
docker compose --profile test run --rm test
# 或强制全量重跑：
docker compose --profile test run --rm test gradle test --rerun-tasks --no-daemon --console=plain

# 前端
cd frontend && npx vitest run && npm run build

# E2E（需先创建 shijiangtai_e2e 库并启动 test-profile 后端 8091）
docker exec -e E2E_API_URL=http://shijiangtai-e2e-app:8080 \
  -e E2E_BASE_URL=http://localhost:5173 \
  e2e-runner npx playwright test --config e2e/playwright.config.ts

# Locust（50 用户 / 60 秒）
docker run --rm --network shijiangtai_default --user 1000:1000 -e HOME=/tmp \
  -v "$PWD/perf/locustfile.py:/mnt/locust/locustfile.py:ro" \
  -v "$PWD/frontend/e2e/.state.json:/state/.state.json:ro" \
  -v "$PWD/docs/team/evidence/2026-12-14-full-process-test-final:/out" \
  -e E2E_STATE=/state/.state.json \
  locustio/locust:2.32.5 -f /mnt/locust/locustfile.py --headless \
  -u 50 -r 5 -t 60s --host http://shijiangtai-e2e-app:8080 \
  --html /out/locust-auth-50u.html --csv /out/locust-auth-50u --only-summary

# Python AI（排除本地 .env）
cp -a ai/. /tmp/ai-final && find /tmp/ai-final -maxdepth 2 -name '.env*' -delete
docker run --rm -v /tmp/ai-final:/app -w /app python:3.12-slim \
  sh -c "pip install -q fastapi 'uvicorn[standard]' pydantic pydantic-settings httpx redis websockets 'pytest>=8.4' 'pytest-asyncio>=1.0' respx && pytest -q"
```

## 12. 局限与未覆盖

- **没有执行 LoadRunner / Diffblue Cover**；替代工具不能提供商业工具的全部能力（协议录制、SLA 场景、自动测试生成）。
- E2E 已补齐至 10 spec / 15 tests，但 E2E-01—06 仍为部分覆盖：三路录制字节上传 / 提交 / M4 自动评测 / M7 评分写入、训练记录选中与报告、保留期清理、CSV/XLSX 导入、M10 搜索 E2E 未执行（见 E2E 报告）。
- 未执行 3 个虚拟课堂并发 20 分钟、M4 3 份评测 <90 s、上传/回放漂移、WS 断线重连的负载场景。
- 未执行 OWASP ZAP、依赖漏洞扫描、axe 可访问性、跨浏览器（Chrome/Edge）与 Safari 兼容性。
- 未执行独立的契约测试 runner；仓库内契约性测试随 JUnit 套件通过。
- 前端未测覆盖率（未安装 coverage provider），只有测试数量与全绿结果。
- 性能结果是本地单实例 + 测试 profile，不是生产 SLA；后端最终全量 4m33s，此前轮次 3m55s / 4m12s / 15m01s 不作为性能基准。
- Python AI 的 4 条 live 测试默认 skip；本轮只验证 mock 路径，不验证真实云 provider SLA。
- 两轮补测后 application 覆盖 M5 97.2% / M6 97.0% / M7 93.4%；剩余未覆盖主要是 infrastructure / API 适配器与部分异常分支。

## 13. 证据索引

| 产物 | 路径 |
|---|---|
| 后端测试摘要（1405 / 0 failed / 6 skipped） | [backend-test-summary.json](2026-12-14-full-process-test-final/backend-test-summary.json) |
| JaCoCo 覆盖率摘要（最终） | [jacoco-summary.json](2026-12-14-full-process-test-final/jacoco-summary.json) |
| 前端 Vitest 结果 / 日志 | [vitest-results.json](2026-12-14-full-process-test-final/vitest-results.json)、[vitest.log](2026-12-14-full-process-test-final/vitest.log) |
| 前端构建日志 | [frontend-build.log](2026-12-14-full-process-test-final/frontend-build.log) |
| Playwright E2E（最终全量 15 tests ×2 轮） | [E2E 报告总结](2026-12-14-e2e-completion.md)、[第 1 轮](2026-12-14-e2e-completion/playwright-e2e-final-run1.log)、[第 2 轮](2026-12-14-e2e-completion/playwright-e2e-final-run2.log) |
| Playwright E2E 首轮 M1 日志（历史） | [playwright-e2e.log](2026-12-14-full-process-test-final/playwright-e2e.log) |
| Locust 50u CSV / HTML / 日志 | [stats](2026-12-14-full-process-test-final/locust-auth-50u_stats.csv)、[HTML](2026-12-14-full-process-test-final/locust-auth-50u.html)、[log](2026-12-14-full-process-test-final/locust-auth-50u.log) |
| Locust 10u CSV / HTML / 日志 | [stats](2026-12-14-full-process-test-final/locust-auth-10u_stats.csv)、[HTML](2026-12-14-full-process-test-final/locust-auth-10u.html)、[log](2026-12-14-full-process-test-final/locust-auth-10u.log) |
| 压测期间容器资源 | [locust-docker-stats.log](2026-12-14-full-process-test-final/locust-docker-stats.log) |
| Python AI JUnit / 日志 | [ai-pytest.xml](2026-12-14-full-process-test-final/ai-pytest.xml)、[ai-pytest.log](2026-12-14-full-process-test-final/ai-pytest.log) |
| 首轮详细报告 / 补测过程 / 历史证据 | [2026-12-14 全流程测试与补测报告](2026-12-14-full-process-test.md) |
| 完整后端 HTML 报告（本地构建产物，不入库） | `server/build/reports/tests/test/index.html` |
| 完整 JaCoCo HTML（本地构建产物，不入库） | `server/build/reports/jacoco/test/html/index.html` |
