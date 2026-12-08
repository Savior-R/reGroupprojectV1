# 日志与可观测补齐（2026-12-01）

> 授权：当前使用者为架构 Owner，明确要求「先保存当前工作区内容，再检查项目日志，没有就补齐日志功能，后面同步文档」。
> 范围：`shared`（Java 日志基础设施）、`m2course` / `m4eval` / `m6training` / `m7teacher` 的异常 advice trace_id 统一、`ai/**`、`frontend/**`、`nginx/**`、`docker-compose.yml`、`docs/**`。
> 跨模块说明：上述模块均非 M1 默认路径，按架构 Owner 的全局权限执行；未修改 API 路径、DTO 字段、数据库表或迁移。M2 / M3 / M4 / M6 / M7 与前端共享层的改动请对应 owner 在合并前追认；接口行为仅新增 `X-Trace-Id` 响应头与错误体 trace_id 一致性，已先更新 `02` §8.1。

## 1. 现状与缺口

| 层 | 原状 | 缺口 |
|---|---|---|
| Java | 42 个类使用 SLF4J；Spring Boot 默认控制台日志 | 无日志配置、无 trace_id 贯穿、无访问日志、异常 advice 各自生成随机 UUID |
| Python | 仅 eval worker 配置 `logging.basicConfig` | FastAPI / provider 无请求日志；worker 与 Web 配置不一致 |
| 前端 | 5 处 `console.warn` | 无结构化 logger、无全局错误捕获、请求无 trace_id、无脱敏 |
| Nginx | 默认 access / error log | 无 trace_id、无耗时字段 |
| Docker | 无 logging 配置 | 容器日志无大小 / 数量上限 |

## 2. 实现

### 2.1 Java

- 新增 `shared/infrastructure/web/TraceIdFilter.java`：最高优先级 Servlet Filter，建立 `trace_id`、写 MDC、回写 `X-Trace-Id`、输出访问日志；健康检查跳过；finally 清理 MDC。
- 新增 `shared/infrastructure/web/TraceId.java`：请求属性 → MDC → 请求头 → UUID 的解析顺序。
- `GlobalExceptionHandler`、`M2ExceptionHandler`、`M4ExceptionHandler`、`TrainingExceptionHandler`、`M7ExceptionHandler` 统一使用 `TraceId.resolve(request)`。
- `application.yml` 增加 logging 配置：业务包 `APP_LOG_LEVEL`、统一 console / file pattern（含 `trace_id`）、可选 `LOGGING_FILE_NAME`、20 MB × 7 天 / 200 MB 轮转。
- M3 Python 适配器（`PythonPerceptionHttpClient` / `PythonAsrStreamClient`）在 MDC 有 trace_id 时透传 `X-Trace-Id`。

### 2.2 Python

- 新增 `ai/app/logging_config.py`：幂等的 `configure_logging()`、`request_id` contextvar、`RequestIdMiddleware`。
- `app/main.py` 启动时配置日志、注册中间件；`ProviderError` 记录 code / status / path，不记录正文。
- `app/config.py` 增加 `log_level`（映射 `LOG_LEVEL`）。
- `app/worker/main.py` 改用共享 `configure_logging()`，删除重复实现。

### 2.3 前端

- 新增 `utils/logger.ts`：级别、scope、结构化上下文、敏感键脱敏。
- `main.ts` 捕获 Vue 全局错误、`window.error`、`unhandledrejection`。
- `api/client.ts` 自动带 `X-Trace-Id`；失败按 4xx / 5xx 分级记录，不记录响应体。
- 课堂 / 面试页 5 处 `console.warn` 改为 `log.warn`。

### 2.4 Nginx / Docker

- Nginx 增加 `map` 生成 / 沿用 trace_id、带 `request_time` / `upstream_time` 的访问日志、stdout/stderr 输出；受保护 API、WebSocket、`/_auth` 显式透传 `X-Trace-Id`。
- Compose 增加 `x-default-logging` 锚点（json-file，10 MB × 3），所有服务启用；app / ai 增加日志级别环境变量。

## 3. 验证

| 验证 | 命令 | 结果 |
|---|---|---|
| Java trace filter / advice | `gradle test --tests 'com.shijiangtai.shared.infrastructure.web.*'` | 通过 |
| Java 模块边界 | `M2ArchitectureTest`、`m3classroom.ArchitectureTest` | 通过 |
| Python 日志 / API | `pytest tests/test_logging.py tests/api/test_app.py` | 9 passed |
| 前端 logger / client | `vitest run src/utils/logger.spec.ts src/api/client.spec.ts` | 15 passed |
| 前端全量 | `vitest run` | 25 files / 184 tests 通过 |
| 前端构建 | `npm run build` | 通过 |
| Nginx 语法 | `nginx -t`（1.27-alpine） | 通过 |
| Compose 配置 | `docker compose config` | 通过 |

说明：后端测试在 `gradle:8.14.3-jdk21` 容器内执行；宿主机无 Gradle wrapper。首次运行清理了 `server/build` 中历史 root 所有产物，未改源码。AI 全量套件中 `tests/test_config.py::test_live_mode_requires_all_provider_keys` 因本机 `ai/.env` 含真实 provider key 而不成立（既有环境依赖，与本次日志改动无关）；日志 / API 定向 9 条通过。

## 4. 文档

- 新增 `docs/design/16-日志与可观测.md`。
- `docs/design/02` §8.1 补充 `X-Trace-Id` 响应头 / 请求头约定。
- `docs/design/09` §8.2 补充前端 logger 与 trace 约定。
- `docs/design/15` §2.11 补充实现位置、配置与脱敏要求。
- `docs/design/README.md` 设计文档清单增加 16。

## 5. 后续

- P1：Micrometer 指标、Prometheus 端点。
- P1：OpenTelemetry / W3C `traceparent`、日志采集（Loki / ELK）。
- P2：按模块补充关键业务日志字段（M3 / M4 / M7）。
