# 2026-12-19 REST API 幂等中间件实现

## 1. 现状评估

项目原有幂等能力是**局部**的，不是 REST 通用能力：

| 已有机制 | 位置 | 说明 |
|---|---|---|
| WS 命令 `command_id` | `SessionActor` 命令历史 | 重复命令返回原 ack；仅覆盖课堂 / 训练 WS |
| M4 评测触发 | `evaluations UNIQUE(source_type, source_id)` + `EvaluationReconciler` | 同一提交 / 训练记录不重复创建评测 |
| M4 回调 | `(evaluation_id, attempt)` + `Idempotency-Key: job_id:attempt` | 重复 / 旧 attempt 回放或忽略 |
| M9 消息 | `messages UNIQUE(conversation_id, sender_account_id, client_message_id)` | 重复发送返回原消息 |
| M1 组织导入 / M5 种子 | 自然键 / 唯一约束 | 重复导入 / 懒初始化不产生重复数据 |
| M3 持久化 / 录制 | 事件 `ON CONFLICT DO NOTHING`、文本 upsert、abort 幂等 | 批处理与录制操作可重试 |
| M3 会话 REST | `start` / `end` 状态检查 | 作为 WS 的幂等兜底 |

缺口：`02 §8.4` 约定的通用 `Idempotency-Key`（创建 / 提交类接口按 key 缓存结果 24 小时）和错误码 `IDEMPOTENCY_CONFLICT` 未实现；带该请求头的任意 REST 写请求此前会直接重复执行。

## 2. 本次实现

### 2.1 数据层

- 新增 `server/src/main/resources/db/migration/V28__shared_api_idempotency.sql`：
  - `ops.idempotency_records`：`(scope, idempotency_key)` 唯一；保存 `request_method` / `request_path` / `request_hash` / `status (in_progress | completed)` / 响应状态、Content-Type、响应体 / `created_at` / `completed_at` / `expires_at`；`expires_at` 索引。
  - 只保存 REST 响应快照，不关联业务表外键；过期行在复用同 key 时按需回收。

### 2.2 后端

- `ErrorCode` 新增 `IDEMPOTENCY_CONFLICT(409)`（与 02 §8.2.1 对齐）。
- `IdempotencyProperties`（`app.idempotency.ttl=PT24H`、`app.idempotency.in-progress-timeout=PT5M`，`application.yml` 可用 `APP_IDEMPOTENCY_TTL` / `APP_IDEMPOTENCY_IN_PROGRESS_TIMEOUT` 覆盖）。
- `IdempotencyStore`（`ops.idempotency_records` 存取）：
  - `start`：`INSERT ... ON CONFLICT DO NOTHING` 抢占 `in_progress`；已存在时校验指纹 / 方法 / 路径：
    - 已完成且未过期 → `REPLAY`；
    - 指纹不同 → 冲突「Idempotency-Key 已用于其他请求」；
    - 同 key 正在处理 → 冲突「相同 Idempotency-Key 的请求正在处理中」；
    - 已过期或 `in_progress` 超过 5 分钟 → 回收后重试抢占。
  - `complete`：保存 2xx 状态码、Content-Type、响应体并刷新 24h 过期时间；`release`：删除未完成预留。
- `IdempotencyFilter`（`@Order(10)`，Spring Security 之后）：
  - 仅处理 `/api/v1/**` 的 POST / PUT / PATCH / DELETE；不带 `Idempotency-Key`、GET / HEAD / OPTIONS、`multipart/form-data`、`/internal/**` 直接放行；
  - key 格式 `[A-Za-z0-9._:-]{1,128}`，非法返回 400 `VALIDATION_ERROR`；
  - scope：JWT `sub` / `HeaderIdentity` 账号（`account:<id>`），未登录为 `anonymous`；
  - 指纹：`SHA-256(method + "\n" + path + "\n" + 排序后的 query + "\n" + 原始 body)`；
  - 首个请求包装 request（可重读 body）与 `ContentCachingResponseWrapper` 执行；2xx 缓存响应，重放返回原状态码 / Content-Type / body 并带 `Idempotency-Replayed: true`；
  - 非 2xx 或处理异常释放预留；存储不可用返回 503 `SERVICE_UNAVAILABLE`。

### 2.3 使用方式

```http
POST /api/v1/courses
Authorization: Bearer <token>
Idempotency-Key: 8f7c6e2a-...
Content-Type: application/json

{...}
```

- 同一账号用同一 key 重试同一请求 → 第二次直接返回首次 2xx 响应（`Idempotency-Replayed: true`），业务只执行一次。
- 同一 key 改请求体 / 路径 / 方法 → 409 `IDEMPOTENCY_CONFLICT`。
- 未带 `Idempotency-Key` 的既有客户端行为不变。

## 3. 测试

新增：

- `server/src/test/java/com/shijiangtai/shared/infrastructure/web/IdempotencyFilterTest.java`（单元）：重放不执行链、成功缓存并透传请求体、409 冲突、非 2xx 释放预留、链异常释放预留、非法 key 400、跳过 GET / 无头 / multipart / 非 API、JWT / HeaderIdentity scope、指纹 query 顺序无关 / body 改变。
- `server/src/test/java/com/shijiangtai/shared/infrastructure/web/IdempotencyFilterIT.java`（真实 PostgreSQL + MockMvc + 安全链）：
  - 同 key 重复建课只落一条课程，第二次重放同响应并带 `Idempotency-Replayed: true`，记录 24h 过期；
  - 同 key 不同请求体返回 409 `IDEMPOTENCY_CONFLICT`；
  - 400 校验失败不缓存，同 key 可修正后重试成功；
  - `in_progress` 返回 409，超过 5 分钟可接管；
  - 过期已完成记录可回收重执行；
  - `IdempotencyStore` 生命周期（STARTED / CONFLICT / REPLAY / release）。

验证结果：

| 项目 | 命令 | 结果 |
|---|---|---|
| 幂等定向测试 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.shared.infrastructure.web.IdempotencyFilter*'` | 通过（单元 9 + 集成 6，共 15 tests；IT 使用真实 PostgreSQL + Flyway V28 + 安全链） |
| 后端全量回归 | `docker compose --profile test run --rm test` | **1448 tests / 0 failed / 0 errors / 6 skipped**（214 test classes，`BUILD SUCCESSFUL`，5m59s；原 1433 + 新增 15） |
| 运行栈冒烟 | 重建启动后 `POST /api/v1/auth/login` 带同一 `Idempotency-Key` 两次 | 首次 200 无重放头；第二次 200 且 `Idempotency-Replayed: true`、body 完全一致；换 body 返回 409 `IDEMPOTENCY_CONFLICT`；`ops.idempotency_records` 写入 `status=completed / response_status=200`（冒烟记录已清理） |

## 4. 边界与说明

- 仅当请求带 `Idempotency-Key` 时启用；不强制所有写接口携带该头，保持既有前后端与脚本兼容。
- `multipart/form-data` 上传（材料 / 屏幕帧）不包装请求体，直接放行；现有接口依靠自然键 / 覆盖语义 / 幂等 abort 处理。
- `/internal/**`（M4 回调、搜索重建）不经过该过滤器；M4 回调已有 `job_id + attempt` 与 `Idempotency-Key` 校验。
- 成功响应按要求缓存 24 小时；如用于含短时效 token / 一次性 ticket 的接口，同一 key 重放会返回首次响应内容（标准幂等语义），调用方应按操作生成新 key。
- 过期记录不做后台全表扫描清理，复用同 key 时回收；`ops.idempotency_records` 有 `expires_at` 索引。
