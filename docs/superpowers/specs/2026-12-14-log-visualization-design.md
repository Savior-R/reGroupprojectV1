# 日志可视化（系统内日志中心）设计

> 日期：2026-12-14　状态：待评审　Owner：M1 / Foundation
> 关联：[16 日志与可观测](../../design/16-日志与可观测.md)、[02 API 与实时协议](../../design/02-API与实时协议.md)、[09 前端设计](../../design/09-前端设计.md)、[10 测试与验收](../../design/10-测试与验收.md)

## 1. 背景与目标

当前运行日志只能通过 `docker compose logs` 查看：多容器输出交错、没有级别/服务/时间筛选，用户和演示者很难快速定位一条请求的完整链路。已有统一 `trace_id`、结构化日志和敏感字段脱敏（`16`），缺的是**采集与可视化**。

目标：

- 在系统内新增仅管理员可见的**日志中心** `/admin/logs`，一屏浏览全部容器日志。
- 支持按服务、级别、`trace_id`、关键字、时间范围筛选；点击行查看完整日志并复制 `trace_id`。
- 自动刷新，新日志追加而不打断用户浏览历史。
- 采集全部容器（Java、Python、Nginx、PostgreSQL / Redis / MinIO 等），不修改各模块日志代码。
- 保留 7 天；Loki 不可用时页面给出明确错误，不影响业务。

非目标：

- 不做指标（Prometheus / Grafana 面板）、告警、OpenTelemetry。
- 不做审计日志业务页（M1/M2 审计表查询仍按原模块设计，另行处理）。
- 不做日志导出、复杂查询语言编辑器、日志下载。
- 不改 Python / Nginx / 其他模块的日志输出格式。
- 不把 Loki / Alloy 端口暴露到宿主机或公网。

## 2. 关键决策

| 决策 | 选择 | 理由 |
|---|---|---|
| 展示形式 | 系统内 `/admin/logs` 页面 | 用户要求“用这个项目的人一眼看到日志”，不跳转外部面板 |
| 日志底座 | Loki + Grafana Alloy | 标准采集/查询、支持 7 天检索；不侵入应用代码 |
| 采集方式 | Alloy 通过只读 `docker.sock` 做服务发现 | 能覆盖全部容器，且只有采集器持有 Docker 访问权 |
| 权限 | 新增 `admin:logs`，仅 admin | 日志含 `account_id`、IP、路径，不向教师/学生开放 |
| 查询模型 | 时间游标（`to = nextTo`）而非 offset 分页 | 日志持续增长，游标更稳定、无需 count |
| 自动刷新 | 5 秒轮询 | 实现简单、无长连接；满足“快速看到新日志” |
| 前端默认 | 业务服务 + Nginx，最近 1 小时 | 避免基础设施噪音；基础设施可手动勾选 |

## 3. 总体架构

```text
所有容器 stdout/stderr
  app / ai / eval-worker / nginx / postgres / redis / minio / elasticsearch / kafka / ...
        ↓ Docker 服务发现（docker.sock 只读，仅 alloy 挂载）
   Grafana Alloy（采集、打 service 标签）
        ↓ Loki push API
   Loki（存储 + LogQL 查询；内部网络；7 天保留；无对外端口）
        ↑ HTTP query_range
   Spring Boot shared/observability
     AdminLogController → LogQueryService → LokiClient
        ↑ GET /api/v1/admin/logs（admin:logs）
   Vue /admin/logs（筛选、控制台列表、自动刷新、行详情）
```

- Loki 只加入 `docker-compose.yml` 的默认网络，不映射宿主端口；后端默认访问 `http://loki:3100`。
- 应用不硬依赖 Loki：Loki 挂掉时应用正常启动，日志接口返回 `503`。
- 不经过 Nginx 新配置：`/api/v1/admin/logs` 走现有 `/api/` 代理。

## 4. 日志采集

### 4.1 Docker Compose

`docker-compose.yml` 新增：

```yaml
loki:
  image: grafana/loki:3.5.0
  command: -config.file=/etc/loki/loki-config.yml
  volumes:
    - ./infra/logging/loki/loki-config.yml:/etc/loki/loki-config.yml:ro
    - loki-data:/loki
  logging: *default-logging
  # 不发布 ports

alloy:
  image: grafana/alloy:1.8.0
  command: run /etc/alloy/config.alloy
  volumes:
    - ./infra/logging/alloy/config.alloy:/etc/alloy/config.alloy:ro
    - /var/run/docker.sock:/var/run/docker.sock:ro
  depends_on: [loki]
  logging: *default-logging
  # 不发布 ports
```

版本号在实现时以当时稳定版为准；卷新增 `loki-data`。

### 4.2 Loki 配置

`infra/logging/loki/loki-config.yml`：

- 单机、文件系统存储，数据目录 `/loki`。
- `auth_enabled: false`（仅内网，由应用权限控制访问）。
- `limits_config.retention_period: 168h`；compactor 开启 `retention_enabled: true`，`delete_request_store: filesystem`。
- 保留最近 7 天；Docker `json-file` 轮转（10 MB × 3）继续作为兜底。

### 4.3 Alloy 配置

`infra/logging/alloy/config.alloy`：

- `discovery.docker` 连接 `unix:///var/run/docker.sock`。
- 用容器标签 `com.docker.compose.service` 生成 `service` 标签；没有该标签时退回容器名。
- 丢弃 `service` 为 `loki` / `alloy` 的目标，避免采集器日志自我放大。
- 输出到 `http://loki:3100/loki/api/v1/push`。
- 不把 `trace_id` 做成标签（高基数），`trace_id` 保留在日志行内，用行过滤查询。

## 5. 后端设计

### 5.1 位置

- 新包 `server/src/main/java/com/shijiangtai/shared/observability/`：
  - `AdminLogController`：REST 入口与参数校验。
  - `LogQueryService`：时间窗、limit 钳制、LogQL 构造、结果解析。
  - `LokiClient`：HTTP 调用 `query_range`，超时与错误映射。
  - `LogEntryView` / `LogQueryResponse`：响应 DTO。
- 配置：`server/src/main/resources/application.yml`
  - `app.log-query.base-url: ${LOKI_URL:http://loki:3100}`
  - `app.log-query.timeout-ms: ${LOG_QUERY_TIMEOUT_MS:3000}`
  - `app.log-query.max-range: 168h`
  - `app.log-query.max-limit: 1000`

### 5.2 API

```http
GET /api/v1/admin/logs
```

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `service` | string，可重复 | 否 | 允许值见 5.4；缺省为 `app`、`ai`、`eval-worker`、`nginx` |
| `level` | string，可重复 | 否 | `DEBUG` / `INFO` / `WARN` / `ERROR` |
| `trace_id` | string | 否 | 正则 `[A-Za-z0-9._-]{1,64}` |
| `keyword` | string | 否 | 长度 ≤ 200，按字面量行过滤 |
| `from` | ISO-8601 | 否 | 默认 `now - 1h` |
| `to` | ISO-8601 | 否 | 默认 `now` |
| `limit` | int | 否 | 默认 200，范围 1—1000 |
| `direction` | string | 否 | `backward`（默认）/ `forward` |

校验规则：

- `from < to`；时间跨度 ≤ 7 天；`to` 不得晚于当前时间 + 1 分钟。
- 至少保留一个服务；未知服务 / 级别返回 `400`。
- 只接受 GET，无请求体。

响应：

```json
{
  "entries": [
    {
      "timestamp": "2026-12-14T10:00:00.123Z",
      "service": "app",
      "stream": "stdout",
      "level": "INFO",
      "trace_id": "8f14e45fceea",
      "message": "2026-12-14 10:00:00.123 INFO [http-nio-8080-exec-1] [trace_id=8f14e45fceea] ... http_request ..."
    }
  ],
  "has_more": true,
  "next_to": "2026-12-14T09:59:00.000Z"
}
```

> 全局 Jackson 使用 `SNAKE_CASE`，Java DTO 字段 `traceId` / `hasMore` / `nextTo` 输出为 `trace_id` / `has_more` / `next_to`。

- `level`、`trace_id` 从日志行解析，解析不到为 `null`（Nginx / 基础设施日志常见）。
- `level` 过滤只在用户选择了**部分**级别时生效；四个级别全选时不下发级别过滤，保证没有级别字段的 Nginx / 基础设施日志仍可见。
- `has_more` 在本次条数达到 `limit` 时为 `true`（近似值，允许下一页为空）。
- `next_to`：`direction=backward` 时为本次最旧一条的时间戳，`direction=forward` 时为最新一条；无结果时为 `null`。前端“加载更早”时作为新的 `to`。

错误：

| HTTP | 错误码 | 场景 |
|---|---|---|
| 400 | `INVALID_ARGUMENT` | 参数非法 / 服务不在白名单 / 时间跨度超限 |
| 403 | `FORBIDDEN` | 非管理员 |
| 503 | `LOG_STORE_UNAVAILABLE` | Loki 超时、连接失败、非 2xx |
| 502 | `LOG_STORE_BAD_RESPONSE` | Loki 返回无法解析的响应 |

错误响应沿用现有全局异常格式，并带 `trace_id`。

### 5.3 LogQL 构造

```text
{service=~"^(app|ai|eval-worker|nginx)$"}
  |~ "(trace_id|request_id)=8f14e45fceea"   // 兼容 Java 与 Python
  |= "timeout"                              // keyword，转义后
  |~ "\\s(DEBUG|INFO|WARN|ERROR)\\s"        // level，可选
```

- `service` 由白名单枚举拼接，不接受任意正则。
- `keyword` 先去掉换行与控制字符，再转义 `\` 与 `"`，作为 `|=` 字面量。
- `trace_id` 只接受 `[A-Za-z0-9._-]{1,64}`；Java 用 `trace_id=`、Python 用 `request_id=`，因此使用 `|~` 同时匹配两者，并转义 `\` 与 `.`。
- 只使用 `query_range`；`start` / `end` 用纳秒时间戳，`limit` 与 `direction` 透传。
- 不拼接任何用户提供的标签名或正则。

### 5.4 服务白名单

默认允许：

- 业务：`app`、`ai`、`eval-worker`、`nginx`
- 基础设施：`postgres`、`redis`、`minio`、`elasticsearch`、`kafka`、`connect`、`search-indexer`

采集器发现的其它容器（如 `loki`、`alloy`、一次性初始化容器）不进入白名单。白名单通过配置维护；新增 compose 服务时同步更新配置与前端下拉。

### 5.5 安全与隐私

- 新增权限码 `admin:logs`，只授予 `admin`。
- 迁移 `V25__m1_admin_logs_permission.sql`：写入 `m1_auth.api_permissions` 与 `account_type_permissions`。实现前确认 `V25` 未被其他模块占用；若已被占用，按团队迁移顺序顺延。
- 先更新 `docs/design/02` 的权限表与接口表，再改实现。
- 不改现有敏感字段脱敏策略；日志中心不额外读取请求体、响应体或数据库。
- Loki 不对外发布；Alloy 的 `docker.sock` 必须只读挂载。

## 6. 前端设计

### 6.1 路由与入口

- `frontend/src/app/router.ts`：新增

```ts
{
  path: '/admin/logs',
  name: 'admin-logs',
  component: () => import('../views/admin/LogsView.vue'),
  meta: { requiresAuth: true, adminOnly: true, layout: 'app', title: '日志中心' },
}
```

- `frontend/src/layouts/AppShell.vue`：管理员导航新增“日志中心”（`add('/admin/logs', '日志中心', ['admin'])`）。该文件属 Score/QA Owner，已获用户授权，仍需 Score/QA 事后追认。
- 非管理员不显示入口；直接访问由路由守卫 403。

### 6.2 页面结构

```text
页头：标题 / 说明 / Loki 状态 / 最后刷新时间 / 暂停 / 刷新
工具栏：服务多选 | 级别多选 | trace_id | 关键字 | 时间范围 | 自动刷新开关
日志面板：时间 | 服务 | 级别 | trace_id | 消息（等宽字体、级别配色）
底部：加载更早 / 条数 / 新日志提示
```

默认值：

- 服务：`app`、`ai`、`eval-worker`、`nginx`。
- 级别：全选。
- 时间：最近 1 小时。
- 自动刷新：开启，5 秒。

### 6.3 交互

- 点击行打开右侧抽屉：完整时间、服务、stream、级别、`trace_id`（可复制）、“只看该 trace”、完整日志文本（保留换行、可滚动）。
- 点击“只看该 trace”：设置 `trace_id` 过滤并把时间范围扩到 24 小时。
- 自动刷新：同一筛选条件重新查询最新 `limit` 条；按 `(timestamp, service, message)` 去重合并；标签页隐藏或抽屉打开时暂停。
- 用户向上滚动时，新日志只累计并显示“有 N 条新日志”提示，不改变滚动位置；“跳到最新”回到顶部并刷新。
- “加载更早”：以当前最旧时间为 `to` 再查一页，向前拼接；页面最多保留 1000 条。
- 空态、加载态、错误态复用现有 `EmptyState` / `LoadingState` / `ErrorState` 风格；Loki 不可用时提示检查 `docker compose ps loki`。
- 不实现日志导出、分享链接、正则搜索。

### 6.4 文件

- `frontend/src/views/admin/LogsView.vue`
- `frontend/src/api/logs.ts`：`queryLogs(params)`、类型 `LogEntryView` / `LogQueryParams` / `LogQueryResult`。
- 复用 M1 的 `authClient`（`frontend/src/api/auth.ts`），只带 `Authorization: Bearer` 与 `X-Trace-Id`；不使用共享层 `api/client.ts`，避免注入 M3 dev 身份头。

## 7. 权限与模块归属

| 文件 / 目录 | Owner | 说明 |
|---|---|---|
| `docker-compose.yml`、`server/src/main/resources/application.yml` | M1 / Foundation | 直接修改 |
| `infra/logging/**`（新增） | M1 / Foundation | 需登记到 `docs/team/01` 路径表 |
| `server/src/main/java/com/shijiangtai/shared/observability/**`（新增） | M1 / Foundation | 需登记到 `docs/team/01` 路径表 |
| `server/src/main/resources/db/migration/V25__m1_admin_logs_permission.sql` | M1 / Foundation | 权限种子 |
| `frontend/src/views/admin/LogsView.vue`、`frontend/src/api/logs.ts` | M1 | 直接修改 |
| `frontend/src/app/router.ts` 的 M1 路由 | M1（代实现） | 按 CLAUDE.md 授权，Score/QA 追认 |
| `frontend/src/layouts/AppShell.vue` | Score/QA | 已获用户授权修改导航，需 Score/QA 追认 |
| `docs/design/02`、`16` | M1 / Foundation | 契约与可观测文档 |
| `docs/design/09` 日志页章节 | Score/QA（M1 页面章节） | 写章节，Score/QA 评审 |
| `docs/team/01` 新增路径行 | 全体 owner 契约 | 已获用户授权登记 |

不改 `m2course`—`m7teacher`、`m9chat`、`m10search`、`ai/**`、`nginx/**`。

## 8. 测试与验收

### 8.1 后端

- UT（`LogQueryService`）：
  - 默认时间窗、最大跨度、`limit` 钳制；
  - 非法服务 / 级别 / `trace_id` / 关键字拒绝；
  - `keyword` 中的引号、反斜杠、换行被转义；
  - LogQL 前缀不包含用户可控的标签名或正则；
  - 日志行级别 / `trace_id` 解析。
- IT（`AdminLogIT`）：
  - admin 调用 200，结果按时间倒序；
  - teacher / student 调用 403；
  - 非法参数 400；
  - Loki 超时 / 连接失败 503；
  - `limit` 与 `nextTo` 向前翻页；
  - Loki 响应解析失败 502。
  - Loki 桩优先使用 Spring `MockRestServiceServer` 或 JDK `HttpServer`，不新增测试依赖。
- 编译与模块边界测试：`ArchitectureTest`、`M2ArchitectureTest`。

### 8.2 前端

- Vitest：`api/logs.spec.ts`（参数序列化、重复参数）、`LogsView` 的去重合并与“新日志”计数。
- `npm run build`（类型检查 + 构建）。
- 组件测试覆盖筛选变更触发查询、错误态展示。

### 8.3 集成 / 手工验收

- `docker compose config` 通过。
- `docker compose up -d loki alloy` 后，触发一次登录 / 课程请求，确认 `app`、`ai`、`nginx` 均有日志进入 Loki。
- 管理员打开 `/admin/logs`：默认 1 小时内出现日志；筛选服务 / 级别 / `trace_id` / 关键字 / 时间均生效。
- 自动刷新：等待新请求，列表出现新行且不跳回顶部。
- 非管理员访问 `/admin/logs` 被拒绝且无导航入口。
- 停止 Loki 后，页面显示 503 错误；恢复后刷新正常。
- 验收通过后补 `docs/team/evidence/2026-12-14-log-visualization.md` 并更新 `docs/team/02-进度看板.md`。

### 8.4 E2E

由 Score/QA Owner 补充：管理员登录 → 进入日志中心 → 看到日志行 → 按服务筛选 → 打开详情 → 复制 trace_id；非管理员 403。

## 9. 部署与运维

- Loki / Alloy 仅内网；不发布端口；不加入 Nginx。
- 资源参考：Loki 约 200—300 MB，Alloy 约 100 MB；无额外数据库。
- 保留 7 天；磁盘增长超预期时调整 `retention_period` 或卷容量。
- 排查命令：
  - `docker compose logs -f loki`
  - `docker compose logs -f alloy`
  - `docker compose ps loki alloy`
- Loki 不可用只影响日志中心，不影响业务；日志接口错误带 `trace_id` 便于对照应用日志。

## 10. 风险与备选

| 风险 | 影响 | 缓解 |
|---|---|---|
| Alloy 挂载 `docker.sock` | 采集器被攻破可访问 Docker API | 只读挂载；不发布端口；镜像固定版本；后续可换 Docker Loki 插件 |
| Loki 磁盘增长 | 占用宿主机空间 | 7 天保留 + compactor；文档给出调整方法 |
| 日志含 PII / 路径 | 管理员可见 | 仅 admin；沿用现有脱敏；不展示请求体 |
| 级别解析依赖文本格式 | 自定义格式可能解析不到 | 解析失败显示 `—`，原始文本始终可读 |
| Loki 查询延迟 | 大时间窗首屏慢 | 默认 1 小时、limit 200；超时 3 秒并给出错误 |
| 新增服务未登记 | 白名单缺服务 | 配置维护；页面服务列表由后端配置驱动 |

备选方案（不采用）：

- 直连 Docker Engine API：无需新容器，但应用获得 Docker 控制面权限，安全风险更高，且无法保留 7 天。
- 共享日志文件 + tail：需修改 Python 日志输出（跨模块），多行堆栈与轮转处理脆弱。
- 独立 Grafana：开发量最小，但不满足“系统内一眼看到”。

## 11. 实施顺序

1. 契约文档：`docs/design/02`（接口 + `admin:logs`）、`16`（采集架构与运维）、`09`（日志页章节）。
2. 基础设施：`infra/logging/**`、`docker-compose.yml`、Loki / Alloy 联调。
3. 后端：`V25` 权限迁移 → `shared/observability` → UT / IT。
4. 前端：`api/logs.ts` → `LogsView.vue` → 路由 → `AppShell` 导航。
5. 手工验收、证据文档、进度看板、Score/QA 追认记录。

## 12. 已确认事项

- 2026-12-14：用户确认做系统内日志中心页，覆盖全部容器，采用 Loki + Alloy，仅管理员可见，包含分页/筛选/详情/自动刷新。
- 2026-12-14：用户授权登记 `infra/logging/**`、`shared/observability/**` 到 `docs/team/01` 路径表。
- 2026-12-14：用户授权修改 `frontend/src/layouts/AppShell.vue` 增加“日志中心”导航；Score/QA Owner 事后追认。
- 2026-12-14：交付约束——完成后不推送到 GitHub，仅在本地保留修改与提交。
