# 2026-12-14 全流程测试报告（架构 Owner）

> 执行人：架构 Owner　日期：2026-12-14　环境：WSL2 / Docker Desktop
> 范围：后端 JUnit/JaCoCo、前端 Vitest + build、M1 Playwright E2E、M1 认证负载、Python AI mock 测试
> 关联：[测试与验收](../../design/10-测试与验收.md)、[模块进度看板](../02-进度看板.md)

## 0. 工具替代声明（先读）

本轮**没有执行 LoadRunner，也没有执行 Diffblue Cover**，报告中的任何数字都不来自这两个工具。

| 要求工具 | 实际使用 | 等价程度 | 说明 |
|---|---|---|---|
| LoadRunner | Locust 2.32.5 | 部分等价 | 覆盖 HTTP 负载、并发用户、成功率、p50/p95/p99、CSV/HTML 报告；不含 VuGen 协议录制、Controller SLA 场景编排、LoadRunner Cloud 报告。 |
| Diffblue Cover | JUnit 5 + JaCoCo | 部分等价 | 覆盖现有测试执行与行/分支覆盖率；**不包含 Diffblue 的自动生成测试能力**。EvoSuite 本轮未执行。 |

本机（WSL 与 Windows 侧）未安装这两个商业工具，且无可用 license；未尝试下载、破解或伪造其运行结果。若后续在授权环境执行，可直接复用本报告的测试数据、场景与判定口径。

## 1. 结论摘要

| 层级 | 工具 | 结果 | 耗时 | 证据 |
|---|---|---|---|---|
| 后端 UT/IT | JUnit 5 + JaCoCo（Diffblue Cover 替代） | **1405 tests / 0 failed / 6 skipped**（含 M5/M6/M7 两轮补测 315）；整体行覆盖 77.9% | 3m55s（最终全量） | [backend-test-summary.json](2026-12-14-full-process-test/backend-test-summary.json)、[jacoco-summary.json](2026-12-14-full-process-test/jacoco-summary.json) |
| 前端组件 | Vitest 5.1.0 | **31 files / 202 tests passed** | 11.76s | [vitest.log](2026-12-14-full-process-test/vitest.log)、[vitest-results.json](2026-12-14-full-process-test/vitest-results.json) |
| 前端构建 | vue-tsc + Vite 8.2.2 | **通过**；主 chunk 913 kB 告警 | 4.64s | [frontend-build.log](2026-12-14-full-process-test/frontend-build.log) |
| E2E | Playwright 1.65.1 | **7 / 7 passed** | 14.3s | [playwright-e2e.log](2026-12-14-full-process-test/playwright-e2e.log) |
| 性能 | Locust 2.32.5（LoadRunner 替代） | 50u × 2 轮均 **0 失败**；登录 p95 820–890 ms，未达 300 ms 基线 | 60s/轮 | [locust-auth-50u_stats.csv](2026-12-14-full-process-test/locust-auth-50u_stats.csv)、[locust-auth-50u-run2_stats.csv](2026-12-14-full-process-test/locust-auth-50u-run2_stats.csv) |
| Python AI | pytest（Python 3.12 容器） | **116 tests / 0 failed / 4 skipped** | — | [ai-pytest.xml](2026-12-14-full-process-test/ai-pytest.xml)、[ai-pytest-clean.log](2026-12-14-full-process-test/ai-pytest-clean.log) |

**总体判断：**

- 未发现 Blocker / Critical 级产品缺陷；后端、前端、E2E、AI mock 测试均无失败。
- 发现 2 项 Major 待办：M1 认证负载未达仓库性能基线；AI 测试会读取本地 `ai/.env`，存在测试隔离/误连真实 provider 风险。M5/M6/M7 经两轮补测：domain 覆盖 99.3% / 99.4% / 96.2%，application 覆盖 97.2% / 97.0% / 93.4%，domain gate 与 F-10 均已关闭。
- 已修复 2 项测试基础设施问题：全量后端测试耗尽 PostgreSQL 连接；M1-T08 E2E 选择器漂移。
- 6 个 M3 教师意图模型测试因缺少 baseline model artifact 被 skip，属于已知覆盖缺口。

## 2. 环境与数据

| 项 | 值 |
|---|---|
| 主机 | WSL2 Linux 6.18，32 vCPU，Docker 可见内存 7.9 GB |
| Docker | 29.6.2 |
| 后端 | Spring Boot 4.1.2 / Java 21，镜像 `shijiangtai-app:latest` |
| 数据库 | `postgres:18-alpine`；`shijiangtai_test`（后端 IT）、`shijiangtai_e2e`（E2E） |
| 缓存 / 存储 | `redis:8-alpine`；MinIO 未参与本轮 M1 路径 |
| 后端 profile | `test`（Mock 邮件/微信，真实 PostgreSQL） |
| E2E | Playwright `v1.65.1-noble` 容器（Chromium 1255）；宿主缺少 `libnspr4.so`，故容器化运行 |
| 压测 | `locustio/locust:2.32.5` |
| Python AI | `python:3.12-slim` 容器；排除 `ai/.env` 后运行 |
| E2E 账号 | `E2E未建校管理员` / `E2E建校管理员` / `E2E教师甲` / `E2E学生甲`，密码 `Passw0rd!23`（仅测试库） |

## 3. 后端测试（JUnit 5 + JaCoCo）

### 3.1 命令与结果

```bash
docker compose --profile test run --rm test
# 报告：
#   server/build/reports/tests/test/index.html
#   server/build/reports/jacoco/test/html/index.html
```

- 结果：205 个测试套件文件，1405 个测试，**0 failures / 0 errors / 6 skipped**。
- Gradle 墙钟 3m55s（最终全量；此前轮次 4m12s / 15m01s 不作为性能基准）。

| 模块 | 测试数 |
|---|---:|
| m3classroom | 713 |
| m4eval | 124 |
| m1auth | 102 |
| m2course | 64 |
| m10search | 36 |
| m7teacher | 105 |
| m6training | 183 |
| shared | 10 |
| m9chat | 7 |
| m5question | 60 |
| ServerApplicationTests | 1 |
| **合计** | **1405** |

### 3.2 覆盖率

整体：行覆盖 **17056 / 21908 = 77.9%**；分支覆盖 **4802 / 7458 = 64.4%**。

| 模块 | 行覆盖（模块） | 分支覆盖 | domain 包行覆盖 | application 行覆盖 | 核心领域 ≥70% 判定 |
|---|---:|---:|---:|---:|---|
| M1 | 75.0% | 47.7% | 84.7% | 75.8% | ✅ |
| M2 | 87.7% | 69.0% | 83.8% | 84.6% | ✅ |
| M3 | 85.6% | 68.8% | 93.4% | 88.3% | ✅ |
| M4 | 79.8% | 66.4% | 89.6% | 88.0% | ✅ |
| M5 | 64.7% | 62.1% | 99.3% | 97.2% | ✅ |
| M6 | 70.1% | 72.3% | 99.4% | 97.0% | ✅ |
| M7 | 68.5% | 66.5% | 96.2% | 93.4% | ✅ |
| M9 | 53.7% | 33.3% | 64.6% | 56.7% | 不在 M1—M7 gate 内 |
| M10 | 63.5% | 50.3% | 95.8% | 85.6% | 不在 M1—M7 gate 内 |
| shared | 89.1% | 58.0% | 97.1% | 100.0% | — |

> 口径：模块行/分支覆盖包含 api、application、infrastructure 等全部主代码；`domain` 列按 `com/shijiangtai/<module>/domain` 聚合，作为 `10 §10` “核心领域行覆盖 ≥70%” 的代理指标。两轮补测后 M5/M6/M7 的 domain 覆盖 99.3% / 99.4% / 96.2%，application 覆盖 97.2% / 97.0% / 93.4%，F-10 已关闭；M7 模块整体 68.5% 距 70% 仅差 1.5 pp，剩余主要在 infrastructure / API 适配器。

### 3.3 首轮失败与修复

补测前首轮 1090 tests 中 2 failed，均为 `WsHeartbeatIT` 的 Spring 上下文加载失败。PostgreSQL 日志出现：

```
FATAL: sorry, too many clients already
```

根因：单个 Gradle JVM 内缓存多个 Spring 上下文，每个上下文各建 Hikari 连接池（默认 10），叠加应用连接后超过 PostgreSQL `max_connections=100`。这是测试基础设施问题，不是业务断言失败。

修复：在 `server/src/main/resources/application-test.yml` 增加

```yaml
spring:
  datasource:
    hikari:
      maximum-pool-size: 4
```

重跑后 1090 tests / 0 failed（补测前基线）；两轮补测后最终全量 1405 tests / 0 failed。首轮证据见 [backend-first-run-failure.md](2026-12-14-full-process-test/backend-first-run-failure.md)。

### 3.4 跳过项

6 个测试被 skip，原因均为 `baseline model artifact not generated`：

- `M3ConfigTeacherIntentTest`：4 条（shadow / unknown / off / active 模式）。
- `LinearTeacherIntentModelArtifactTest`：2 条（artifact 加载 / hybrid 规则）。

这 6 条不阻断本轮发布判断，但意味着 M3 本地线性意图模型的“模型产物存在”路径未在本轮验证。

### 3.5 第一轮补测：M5/M6/M7 领域与关键应用（2026-12-14，架构 Owner）

> 归属：M5 / M6 / M7 分别属于对应模块 owner。本轮由架构 Owner 按用户指令补测，测试文件归模块所有，**待模块 owner 追认**；未修改生产代码。

| 模块 | 补测前测试数 | 新增测试方法 | 第一轮后测试数 | 覆盖重点 |
|---|---:|---:|---:|---|
| M5 | 4 | 56 | 60 | Category / Question 校验与 View 映射；QuestionBankApplicationService / QueryService；LibraryInitializer；SeedService |
| M6 | 12 | 104 | 116 | TrainingMaterial / Record / Template / Publication / Snapshot 状态与校验；ConfigFactory；TemplateLifecycle / Reconciler；Cleanup；SessionLifecycle；RecordCleanupExecutor；MaintenanceScheduler |
| M7 | 17 | 69 | 86 | GradingConfig / ScoreMath / FinalScore / TeacherScore / AI snapshot；M7AccessPolicy；GradingConfigService；TeacherScoreService；FinalScoreService |
| **合计** | **33** | **229** | **262** | — |

第一轮覆盖率变化（全量套件，JaCoCo；第二轮 application 补测见 §3.6）：

| 模块 | domain 第一轮前 | domain 第一轮后 | application 第一轮前 | application 第一轮后 | 模块行覆盖第一轮后 |
|---|---:|---:|---:|---:|---:|
| M5 | 28.5% | **99.3%** | 12.9% | **97.2%** | 64.7% |
| M6 | 38.6% | **98.9%** | 13.2% | **29.1%** | 37.8% |
| M7 | 67.1% | **96.2%** | 8.8% | **38.4%** | 38.4% |

第一轮结论：M5/M6/M7 的核心领域行覆盖均达到 `10 §10` 的 70% gate，F-02 的 domain 缺口已关闭；第一轮整体行覆盖从 65.4% 提升到 **71.2%**，分支从 51.3% 提升到 **57.6%**。M6/M7 的 application 残余缺口在第二轮关闭（见 §3.6）。

### 3.6 第二轮补测：M6/M7 application 层（2026-12-14，架构 Owner）

> 归属同上：测试文件归 M6 / M7 owner，**待模块 owner 追认**；未修改生产代码。

新增 13 个测试文件、86 个测试方法（M6 67、M7 19）：

- M6：`TrainingTemplateServiceImplTest`、`TrainingSessionServiceImplTest`、`TrainingTemplatePublicationServiceImplTest`、`TrainingMaterialServiceImplTest`、`TrainingRecordServiceImplTest`。
- M7：`GradingSubmissionQueryServiceTest`、`StatisticsQueryServiceTest`、`StudentResultQueryServiceTest`、`LeaderboardQueryServiceTest`、`TeacherScoreBatchServiceTest`、`CsvExportServiceExportTest`、`FinalScoreReconcilerTest`、`EvaluationTerminalListenerTest`。

| 模块 | 第一轮后测试数 | 新增方法 | 最终测试数 | application 第一轮后 | application 最终 | 模块行覆盖第一轮后 | 模块行覆盖最终 |
|---|---:|---:|---:|---:|---:|---:|---:|
| M6 | 116 | 67 | 183 | 29.1% | **97.0%** | 37.8% | **70.1%** |
| M7 | 86 | 19 | 105 | 38.4% | **93.4%** | 38.4% | **68.5%** |
| **合计** | **202** | **86** | **288** | — | — | — | — |

整体结果：行覆盖 **77.9%**（17056 / 21908），分支覆盖 **64.4%**（4802 / 7458）；M5/M6/M7 domain 覆盖 99.3% / 99.4% / 96.2%。

结论：**F-10 关闭**；M5/M6/M7 的 domain 与 application 覆盖均已达到或接近 90%+。M7 模块整体 68.5% 距 70% 仅差 1.5 pp，剩余主要在 infrastructure / API 适配器，不影响核心领域 gate。

## 4. 前端单元测试与构建

```bash
cd frontend
npx vitest run
npm run build
```

- Vitest：**31 files / 202 tests passed**，11.76s。
- 构建：`vue-tsc -b && vite build` 通过，4.64s。
- 告警：主 chunk `index-D3Nk1CeJ.js` 913.01 kB（gzip 288.93 kB），超过 Vite 500 kB 提示阈值；不影响正确性，但首屏加载可继续做代码分割。
- 测试告警：`ClassroomPage.spec.ts` 出现一次 Vue Router `onBeforeRouteLeave()` 无活跃路由的 warning；测试通过，属于测试挂载方式噪声，建议后续清理。

## 5. E2E（Playwright）

```bash
docker exec -e E2E_API_URL=http://shijiangtai-e2e-app:8080 \
  -e E2E_BASE_URL=http://localhost:5173 \
  e2e-runner npx playwright test --config e2e/playwright.config.ts
```

结果：**7 / 7 passed**，14.3s；3 个 spec 文件。

| 用例 | 覆盖内容 | 用例数 | 结果 |
|---|---|---:|---|
| M1-T08 | 头部账号信息只读；无修改资料/密码接口 | 2 | ✅ |
| M1-T09 | 未建校管理员强制 `/admin/setup`；建校后可进入管理端 | 2 | ✅ |
| M1-T10 | 学生/教师前端 403 重定向；后端 RBAC 403 | 3 | ✅ |

**发现与修复：** 当前 AppShell 已从 `.app-shell__name` / `.app-shell__account-link` 改为 `.account__name` + 账号菜单中的「账号与安全」链接，原 E2E 选择器失效。已将 `m1-t08-account-readonly.spec.ts` 改为角色定位器 + 当前 DOM，重跑后 7/7 通过。

该文件属于 **Score/QA Owner**；本次由架构 Owner 按全流程回归需要做最小测试维护，**待 Score/QA Owner 追认**。未修改前端业务实现。

**环境说明：** WSL 宿主缺少 `libnspr4.so`，Playwright 浏览器无法直接启动；本轮使用官方 Playwright 容器运行，不是产品缺陷。

## 6. 性能测试（Locust，替代 LoadRunner）

### 6.1 场景

沿用 `perf/locustfile.py` 的 M1 认证混合场景：

| 任务 | 权重 | 端点 |
|---|---:|---|
| 正确密码登录 | 2 | `POST /api/v1/auth/login` |
| 错误密码登录 | 1 | `POST /api/v1/auth/login`（期望 401） |
| 当前账号 | 3 | `GET /api/v1/auth/me`（Bearer） |
| 公开学校选项 | 1 | `GET /api/v1/public/schools` |

### 6.2 结果

| 场景 | 请求数 | 失败 | RPS | 登录 p50 / p95 | `/auth/me` p50 / p95 | 公开接口 p95 | 聚合 p95 |
|---|---:|---:|---:|---:|---:|---:|---:|
| 50 用户，5/s 爬坡，60s（第 1 轮） | 2154 | 0 | 36.47 | 550 / 820 ms | 13 / 290 ms | 270 ms | 750 ms |
| 50 用户，5/s 爬坡，60s（第 2 轮） | 2129 | 0 | 35.60 | 570 / 890 ms | 10 / 310 ms | 320 ms | 790 ms |
| 10 用户，2/s 爬坡，30s（基线） | 213 | 0 | 7.51 | 530 / 640 ms | 10 / 20 ms | 12 ms | 620 ms |

- 登录成功率：**100%**（两轮 50u + 10u 均无失败）。
- `/auth/me` 成功率：**100%**。
- 无 5xx，无连接池错误。

### 6.3 与仓库基线对比

`perf/README.md` 的建议基线：登录成功率 ≥99%；`/auth/me` 成功率 ≥99.9%；登录 p95 ≤300 ms；`/auth/me` p95 ≤100 ms。

| 指标 | 基线 | 10u | 50u 第 1 轮 | 50u 第 2 轮 | 判定 |
|---|---:|---:|---:|---:|---|
| 登录成功率 | ≥99% | 100% | 100% | 100% | ✅ |
| `/auth/me` 成功率 | ≥99.9% | 100% | 100% | 100% | ✅ |
| 登录 p95 | ≤300 ms | 640 ms | 820 ms | 890 ms | ❌ |
| `/auth/me` p95 | ≤100 ms | 20 ms | 290 ms | 310 ms | 10u ✅；50u ❌ |
| 5xx | 0 | 0 | 0 | 0 | ✅ |

### 6.4 资源与根因

- 应用容器 CPU 采样：526% → 887% → 905% → 879% → 835% → 357% → 964% → **1041%**（约 10.4 核峰值）；内存 556–562 MiB。
- Locust 容器：CPU 6–11%，内存约 42 MiB。
- 根因：登录使用 BCrypt cost 12（`M1-T02`），单次校验约 0.5–0.6 s；50 并发下应用把约 10 个核用于 BCrypt，CPU 饱和后 `/auth/me` 等轻量请求也被排队，p95 从 20 ms 抬到 290–310 ms。10 用户时登录 p95 仍为 640 ms，说明 **300 ms 基线在本机单实例 + BCrypt cost 12 下本身不可达**，与并发无关。
- 建议：
  1. 由架构 / 安全 owner 复核“登录 p95 ≤300 ms”基线是否仍适用，或在安全策略允许下评估 BCrypt cost。
  2. 若保留基线，需要为认证路径做容量规划（多副本、独立认证服务、限流/排队），而不是只调连接池。
  3. 当前 Hikari 默认池 10 在 50u 下未出现获取连接失败；数据库不是本轮瓶颈。

> 本轮只覆盖 M1 认证 HTTP 路径。`10 §8.1` 的 3 个虚拟课堂并发 20 分钟、M4 3 份评测 <90 s、上传/回放漂移等未执行。

## 7. Python AI 测试

```bash
# 在 python:3.12-slim 容器中，使用排除 ai/.env 的副本
pytest -q -p no:cacheprovider --junitxml=/out/ai-pytest.xml
```

- 结果：**116 tests / 0 failed / 4 skipped**（4 条为真实云 live 测试，默认跳过）。
- 首轮直接挂载仓库 `ai/` 时 1 条失败：`test_live_mode_requires_all_provider_keys` 期望缺少 provider key 时抛 `RuntimeError`，但本地 `ai/.env` 提供了真实 key，`build_container` 成功进入 live 模式。排除 `.env` 后通过。
- 这是**测试隔离问题**：pytest 不应读取开发者本地 `.env`，否则测试可能误连真实 DeepSeek/OCR/ASR（取决于用例与开关）。建议在测试 fixture 中清空/覆盖 `DEEPSEEK_API_KEY`、`OCR_API_KEY`、`ASR_API_KEY`，或让 `Settings` 在测试环境忽略 `.env`；不要依赖 CI 恰好没有 `.env` 来保证安全。

## 8. 缺陷与风险清单

| ID | 级别 | 发现 | 状态 / 建议 |
|---|---|---|---|
| F-01 | Major | 50u 登录 p95 820–890 ms、`/auth/me` p95 290–310 ms，未达 `perf/README.md` 基线；10u 登录 p95 仍 640 ms | 待架构/安全 owner 复核基线或做认证容量规划；不是功能缺陷 |
| F-02 | Major（domain gate 已关闭） | 补测前 M5 / M6 / M7 domain 行覆盖 28.5% / 38.6% / 67.1%，低于 `10 §10` 核心领域 70% | 已新增 315 个测试；补测后 99.3% / 99.4% / 96.2%，均 ≥70% |
| F-03 | Major（已修复） | 全量后端测试耗尽 PostgreSQL `max_connections=100`，首轮 2 failed | `application-test.yml` 限制 Hikari 池为 4；重跑 0 failed |
| F-04 | Minor（已修复） | M1-T08 E2E 使用已删除的 `.app-shell__*` 选择器 | 已改为 `.account__name` + 账号菜单「账号与安全」；待 Score/QA 追认 |
| F-05 | Major（未修复） | AI 测试读取本地 `ai/.env`，可误用真实 provider key | 测试 fixture 清空 provider 环境变量 / 测试环境忽略 `.env` |
| F-06 | Minor | 6 条 M3 教师意图模型测试因缺少 baseline artifact skip | 生成并提交 baseline artifact，或在 CI 明确该路径不覆盖 |
| F-07 | Minor | 前端主 chunk 913 kB（gzip 289 kB）超过 Vite 500 kB 提示 | 评估路由级代码分割 / 依赖拆包 |
| F-08 | Minor | `ClassroomPage.spec.ts` 出现 Vue Router `onBeforeRouteLeave()` warning | 清理测试挂载方式，避免噪声 |
| F-09 | 环境 | WSL 宿主缺 `libnspr4.so`，Playwright 浏览器无法直接启动 | 已用官方 Playwright 容器绕过；CI 可用 `mcr.microsoft.com/playwright` 镜像 |
| F-10 | Major（已关闭） | 第一轮后 M6 application 行覆盖 29.1%、M7 38.4% | 第二轮新增 86 个应用层测试；最终 M5 97.2% / M6 97.0% / M7 93.4%，F-10 关闭 |

## 9. 与 `docs/design/10` 测试分层的对应

| 层级 | 本轮是否执行 | 说明 |
|---|---|---|
| UT | ✅ | 后端 JUnit 1405（含 M5/M6/M7 两轮补测 315）、前端 Vitest 202、Python AI 116 |
| IT | ✅ | 后端 `test` profile + 真实 PostgreSQL；M1/M2/M3/M4/M9/M10 等 IT 均通过 |
| 契约 CT | ◐ | 仓库内有 `RecordingWireContractTest` 等契约性测试并随套件通过，但没有独立的契约 fixture runner / 生产方-消费方校验 |
| E2E | ◐ | 仅执行 M1-T08/T09/T10（`10 §6.1`）；E2E-01—06 六组场景未执行 |
| 非功能 NFR | ◐ | 执行 M1 认证负载；未执行 3 课堂/20 分钟、M4 90s、上传/回放漂移、ZAP 安全扫描、axe 可访问性、跨浏览器 |

## 10. 变更清单（本轮测试相关）

| 文件 | 归属 | 变更 | 跨模块 | 确认 |
|---|---|---|---|---|
| `server/build.gradle.kts` | M1 Foundation | 增加 `jacoco` 插件、`jacocoTestReport`（XML + HTML） | 否 | 本人（架构 Owner） |
| `server/src/main/resources/application-test.yml` | M1 Foundation（`application*.yml`） | 测试 profile Hikari `maximum-pool-size: 4` | 影响所有模块的测试基础设施，不改生产配置 | 架构 Owner |
| `frontend/e2e/tests/m1-t08-account-readonly.spec.ts` | Score/QA Owner | 更新失效选择器为当前 AppShell 账号菜单 | 是 | 架构 Owner 临时维护，**待 Score/QA Owner 追认** |
| `server/src/test/java/com/shijiangtai/m5question/**`、`m6training/**`、`m7teacher/**` | M5 / M6 / M7 Owner | 两轮共新增 38 个测试文件、315 个领域/应用测试方法（其中第二轮 application 层 13 个文件、86 个方法） | 是（模块测试） | 架构 Owner 补测，**待模块 owner 追认**；未改生产代码 |
| `docs/team/02-进度看板.md` | 团队看板 | 更新 M1/M5/M6/M7 测试行 + 本报告链接 | 文档 | 架构 Owner |
| `docs/design/10-测试与验收.md` | 测试设计 | 更新 M1/M5/M6/M7 执行状态说明 | 文档 | 架构 Owner |
| `docs/team/evidence/2026-12-14-full-process-test.md` 及同目录产物 | 证据 | 本报告与原始 CSV/JSON/日志 | 否 | 架构 Owner |

未修改 API / DTO / 错误码 / WebSocket 事件 / 数据库表 / 外键 / 迁移；无契约变更。

## 11. 复现命令

```bash
# 后端全量 + JaCoCo
docker compose --profile test run --rm test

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
  -v "$PWD/docs/team/evidence/2026-12-14-full-process-test:/out" \
  -e E2E_STATE=/state/.state.json \
  locustio/locust:2.32.5 -f /mnt/locust/locustfile.py --headless \
  -u 50 -r 5 -t 60s --host http://shijiangtai-e2e-app:8080 \
  --html /out/report.html --csv /out/report

# Python AI（排除本地 .env）
cp -a ai /tmp/ai-test && find /tmp/ai-test -maxdepth 2 -name '.env*' -delete
docker run --rm -v /tmp/ai-test:/app -w /app python:3.12-slim \
  sh -c "pip install -q fastapi 'uvicorn[standard]' pydantic pydantic-settings httpx redis websockets 'pytest>=8.4' 'pytest-asyncio>=1.0' respx && pytest -q"
```

## 12. 局限与未覆盖

- **没有执行 LoadRunner / Diffblue Cover**；替代工具不能提供商业工具的全部能力（协议录制、SLA 场景、自动测试生成）。
- 未执行完整 E2E-01—06（课程任务闭环、结构化面试、训练、管理员组织、归档保留、跨校隔离），仅执行 M1 的 3 个 spec。
- 未执行 3 个虚拟课堂并发 20 分钟、M4 3 份评测 <90 s、上传/回放漂移、WS 断线重连的负载场景。
- 未执行 OWASP ZAP、依赖漏洞扫描、axe 可访问性、跨浏览器（Chrome/Edge）与 Safari 兼容性。
- 未执行独立的契约测试 runner；仓库内契约性测试随 JUnit 套件通过。
- 前端未测覆盖率（未安装 coverage provider），只有测试数量与全绿结果。
- 性能结果是本地单实例 + 测试 profile，不是生产 SLA；后端最终全量 3m55s，此前轮次 4m12s / 15m01s 不作为性能基准。
- 两轮补测后 application 覆盖 M5 97.2% / M6 97.0% / M7 93.4%；剩余未覆盖主要是 infrastructure / API 适配器与部分异常分支，M7 模块整体 68.5%。
- Python AI 的 4 条 live 测试默认 skip；本轮只验证 mock 路径，不验证真实云 provider SLA。
- JaCoCo 的模块级覆盖率包含非 domain 代码；domain 列是 gate 的代理口径，不是逐类精确判定。

## 13. 证据索引

| 产物 | 路径 |
|---|---|
| 后端测试摘要（1405 / 0 failed / 6 skipped） | [backend-test-summary.json](2026-12-14-full-process-test/backend-test-summary.json) |
| JaCoCo 覆盖率摘要（最终） | [jacoco-summary.json](2026-12-14-full-process-test/jacoco-summary.json) |
| 第一轮补测前基线摘要 | [backend-test-summary-before-m567.json](2026-12-14-full-process-test/backend-test-summary-before-m567.json)、[jacoco-summary-before-m567.json](2026-12-14-full-process-test/jacoco-summary-before-m567.json) |
| 第二轮 application 补测前基线摘要 | [backend-test-summary-before-m67-app.json](2026-12-14-full-process-test/backend-test-summary-before-m67-app.json)、[jacoco-summary-before-m67-app.json](2026-12-14-full-process-test/jacoco-summary-before-m67-app.json) |
| 首轮连接池失败摘要 | [backend-first-run-failure.md](2026-12-14-full-process-test/backend-first-run-failure.md) |
| 前端 Vitest 结果 / 日志 | [vitest-results.json](2026-12-14-full-process-test/vitest-results.json)、[vitest.log](2026-12-14-full-process-test/vitest.log) |
| 前端构建日志 | [frontend-build.log](2026-12-14-full-process-test/frontend-build.log) |
| Playwright E2E 日志 | [playwright-e2e.log](2026-12-14-full-process-test/playwright-e2e.log) |
| Locust 50u 第 1 轮 CSV / HTML / 日志 | [stats](2026-12-14-full-process-test/locust-auth-50u_stats.csv)、[HTML](2026-12-14-full-process-test/locust-auth-50u.html)、[log](2026-12-14-full-process-test/locust-auth-50u.log) |
| Locust 50u 第 2 轮 CSV / HTML / 日志 | [stats](2026-12-14-full-process-test/locust-auth-50u-run2_stats.csv)、[HTML](2026-12-14-full-process-test/locust-auth-50u-run2.html)、[log](2026-12-14-full-process-test/locust-auth-50u-run2.log) |
| Locust 10u 基线 CSV / HTML / 日志 | [stats](2026-12-14-full-process-test/locust-auth-10u_stats.csv)、[HTML](2026-12-14-full-process-test/locust-auth-10u.html)、[log](2026-12-14-full-process-test/locust-auth-10u.log) |
| 压测期间容器资源 | [locust-docker-stats.log](2026-12-14-full-process-test/locust-docker-stats.log) |
| Python AI JUnit / 日志 | [ai-pytest.xml](2026-12-14-full-process-test/ai-pytest.xml)、[ai-pytest-clean.log](2026-12-14-full-process-test/ai-pytest-clean.log) |
| 完整后端 HTML 报告（本地构建产物，不入库） | `server/build/reports/tests/test/index.html` |
| 完整 JaCoCo HTML（本地构建产物，不入库） | `server/build/reports/jacoco/test/html/index.html` |
