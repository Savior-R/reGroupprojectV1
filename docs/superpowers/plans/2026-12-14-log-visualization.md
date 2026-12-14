# 日志可视化（系统内日志中心）Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在系统内新增仅管理员可见的 `/admin/logs` 日志中心，通过 Loki + Alloy 采集全部容器日志，支持服务/级别/trace_id/关键字/时间筛选、自动刷新和行详情。

**Architecture:** Alloy 通过只读 `docker.sock` 发现并采集全部容器 stdout/stderr，推送到仅内网可达的 Loki；Spring Boot `shared/observability` 把筛选参数转换为 LogQL，经 `RestClient` 查询 Loki，再解析级别与 trace_id；Vue 管理页轮询该接口并用时间游标加载更早日志。

**Tech Stack:** Java 21 / Spring Boot 4.1.2 / Spring Framework 7 / Jackson 3（`tools.jackson`）/ PostgreSQL Flyway / Vue 3 + TypeScript + Vitest + Element Plus / Grafana Loki 3.x + Alloy 1.x / Docker Compose。

**Spec:** `docs/superpowers/specs/2026-12-14-log-visualization-design.md`

## Global Constraints

- 所有后端 JSON 使用全局 `SNAKE_CASE`：Java `traceId` / `hasMore` / `nextTo` 输出为 `trace_id` / `has_more` / `next_to`。
- JSON 解析使用 Jackson 3 的 `tools.jackson.databind.*`，不要引入 `com.fasterxml.jackson` 到新代码。
- 仅 `admin` 角色可访问；权限码固定为 `admin:logs`；接口路径固定为 `GET /api/v1/admin/logs`。
- 时间范围最大 7 天；`limit` 默认 200、最大 1000；Loki 保留 168 小时。
- Loki / Alloy 不映射宿主端口，不加入 Nginx；`docker.sock` 只读挂载。
- 日志查询不拼接用户可控的标签名或正则；`service` 走白名单，`trace_id` / `keyword` 必须转义。
- 不改 `m2course`—`m7teacher`、`m9chat`、`m10search`、`ai/**`、`nginx/**` 的代码。
- 前端日志 API 使用 M1 的 `authClient`，不用共享层 `api/client.ts`。
- 完成后**不执行 `git push`**；只做本地分支与提交。
- 迁移版本当前最大为 `V24`；本计划使用 `V25`，执行前再确认一次未被占用。

## Review Focus

- 用户输入进入 LogQL：`keyword` 含引号 / 反斜杠 / 换行，`trace_id` 含非法字符时，必须被拒绝或转义，不能改变查询结构。
- 极端时间窗与 limit：`from` 早于 7 天、`to` 在未来、`limit` 为 0 / 负数 / 超大值时，接口必须返回 400 或钳制到安全值，不能拖垮 Loki。
- Loki 不可用 / 返回非 JSON：接口返回 503 / 502 并带 `trace_id`，应用其他接口不受影响，页面显示错误而不是白屏。
- 权限：教师 / 学生 / 未登录访问 `/api/v1/admin/logs` 与 `/admin/logs` 必须分别被 403 / 401 / 路由守卫拒绝。
- 自动刷新与历史浏览：5 秒轮询产生重复行时要去重；用户向上滚动后新日志不得强制把视口拉回顶部。

---

### Task 1: 契约、归属与文档

**Files:**
- Modify: `docs/design/02-API与实时协议.md`
- Modify: `docs/design/16-日志与可观测.md`
- Modify: `docs/design/09-前端设计.md`
- Modify: `docs/team/01-模块归属与修改规则.md`
- Test: 无代码测试；用 `rg` 校验文档条目

**Interfaces:**
- Consumes: 已确认的 spec `docs/superpowers/specs/2026-12-14-log-visualization-design.md`
- Produces: `admin:logs` 权限码、`GET /api/v1/admin/logs` 契约、`infra/logging/**` 归属行，供后续任务引用

- [ ] **Step 1: 创建本地功能分支（不推送）**

```bash
git switch -c feat/m1-log-center
```

- [ ] **Step 2: 在 `docs/design/02-API与实时协议.md` 增加权限与接口**

权限表（约 122 行）增加：

```markdown
| `admin:logs` | 查看运行日志（仅管理员） |
```

角色矩阵（约 163 行）增加：

```markdown
| `admin:logs` | — | — | ✓ |
```

管理员接口表（约 239 行 `PUT /api/v1/admin/teachers/{account_id}/roles` 之后）增加：

```markdown
| GET | `/api/v1/admin/logs` | `admin:logs` | 日志中心：按服务 / 级别 / `trace_id` / 关键字 / 时间查询；`limit` 默认 200，最大 1000 |
```

- [ ] **Step 3: 在 `docs/design/16-日志与可观测.md` 增加日志中心章节**

在当前 `## 11. 后续` 之前插入新章节，并把原 `## 11. 后续` 改为 `## 12. 后续`：

```markdown
## 11. 日志中心（V1.2）

- 采集：`docker-compose.yml` 内的 Grafana Alloy 通过只读 `docker.sock` 发现所有容器，按 `com.docker.compose.service` 打 `service` 标签，推送 Loki。
- 存储：Loki 单机文件系统模式，卷 `loki-data`，保留 168 小时；不发布宿主端口，仅应用容器访问 `http://loki:3100`。
- 查询：`GET /api/v1/admin/logs`（`admin:logs`），后端把服务 / 级别 / `trace_id` / 关键字 / 时间转换为 LogQL `query_range`；最大跨度 7 天，`limit` 最大 1000。
- 页面：`/admin/logs` 仅管理员可见，5 秒轮询、服务 / 级别 / `trace_id` / 关键字 / 时间筛选、行详情与“加载更早”。
- 失败隔离：Loki 不可用时日志接口返回 503，业务接口不受影响。
```

原 §11 的 P1 条目改为：

```markdown
- P1：Grafana 面板与告警；当前已落地 Loki 采集和系统内日志中心，未接 Grafana / 告警。
```

- [ ] **Step 4: 在 `docs/design/09-前端设计.md` 增加页面条目**

路由表（`### 4.1 路由表`）增加：

```markdown
| `/admin/logs` | 日志中心 | 管理员 | AppShell |
```

在 `### 6.6 报告页` 之后增加：

```markdown
### 6.7 日志中心（管理员）

- 深色等宽日志面板：时间、服务、级别、trace_id、消息；ERROR / WARN / INFO / DEBUG 分级配色。
- 工具栏：服务多选、级别多选、trace_id、关键字、时间范围（15m / 1h / 6h / 24h / 7d）。
- 默认最近 1 小时、业务服务 + Nginx、5 秒自动刷新；向上滚动时不强制跳回顶部，显示“有新日志”提示。
- 点击行打开详情抽屉，可复制 trace_id 或“只看该 trace”；底部“加载更早”使用时间游标。
```

- [ ] **Step 5: 在 `docs/team/01-模块归属与修改规则.md` §3.3 共享路径表增加一行**

```markdown
| `infra/logging/**` | Foundation Owner | Loki / Alloy 配置与采集说明 |
```

> `server/src/main/java/com/shijiangtai/shared/**` 已在表中由 Foundation Owner 覆盖，`shared/observability/**` 无需新增行。

- [ ] **Step 6: 校验文档条目**

Run:

```bash
rg -n "admin:logs" docs/design/02-API与实时协议.md docs/design/16-日志与可观测.md
rg -n "日志中心" docs/design/09-前端设计.md docs/design/16-日志与可观测.md
rg -n "infra/logging" docs/team/01-模块归属与修改规则.md
```

Expected: 每条命令至少 1 行命中，且 `02` 中权限表、角色矩阵、接口表三处都有 `admin:logs`。

- [ ] **Step 7: 提交（不推送）**

```bash
git add docs/design/02-API与实时协议.md docs/design/16-日志与可观测.md docs/design/09-前端设计.md docs/team/01-模块归属与修改规则.md docs/superpowers/specs/2026-12-14-log-visualization-design.md
git commit -m "docs(observability): 定义日志中心接口与归属"
```

---

### Task 2: Loki + Alloy 基础设施

**Files:**
- Create: `infra/logging/loki/loki-config.yml`
- Create: `infra/logging/alloy/config.alloy`
- Create: `infra/logging/README.md`
- Modify: `docker-compose.yml`（services + volumes）
- Test: `docker compose config`、启动 Loki/Alloy 后查日志

**Interfaces:**
- Consumes: 无
- Produces: Compose 服务 `loki`（内部 `http://loki:3100`）、`alloy`；Loki 标签 `service`，供 Task 3—5 的后端查询使用

- [ ] **Step 1: 写 Loki 配置**

`infra/logging/loki/loki-config.yml`：

```yaml
auth_enabled: false

server:
  http_listen_port: 3100
  grpc_listen_port: 9096

common:
  instance_addr: 127.0.0.1
  path_prefix: /loki
  storage:
    filesystem:
      chunks_directory: /loki/chunks
      rules_directory: /loki/rules
  replication_factor: 1
  ring:
    kvstore:
      store: inmemory

schema_config:
  configs:
    - from: 2024-04-01
      store: tsdb
      object_store: filesystem
      schema: v13
      index:
        prefix: index_
        period: 24h

limits_config:
  retention_period: 168h
  reject_old_samples: true
  reject_old_samples_max_age: 168h

compactor:
  working_directory: /loki/compactor
  retention_enabled: true
  delete_request_store: filesystem
```

- [ ] **Step 2: 写 Alloy 配置**

`infra/logging/alloy/config.alloy`：

```alloy
discovery.docker "containers" {
  host = "unix:///var/run/docker.sock"
}

discovery.relabel "logs" {
  targets = discovery.docker.containers.targets

  rule {
    source_labels = ["__meta_docker_container_label_com_docker_compose_service"]
    target_label  = "service"
  }

  rule {
    source_labels = ["__meta_docker_container_name"]
    regex         = "/(.*)"
    target_label  = "container"
  }

  rule {
    source_labels = ["service"]
    regex         = "loki|alloy"
    action        = "drop"
  }
}

loki.source.docker "containers" {
  host       = "unix:///var/run/docker.sock"
  targets    = discovery.relabel.logs.output
  forward_to = [loki.write.default.receiver]
}

loki.write "default" {
  endpoint {
    url = "http://loki:3100/loki/api/v1/push"
  }
}
```

- [ ] **Step 3: 增加 Compose 服务与卷**

在 `docker-compose.yml` 的 `services:` 内、`postgres` 之前增加：

```yaml
  loki:
    image: grafana/loki:3.5.0
    command: ["-config.file=/etc/loki/loki-config.yml"]
    logging: *default-logging
    restart: unless-stopped
    volumes:
      - ./infra/logging/loki/loki-config.yml:/etc/loki/loki-config.yml:ro
      - loki-data:/loki

  alloy:
    image: grafana/alloy:v1.8.0
    command: ["run", "/etc/alloy/config.alloy"]
    logging: *default-logging
    restart: unless-stopped
    volumes:
      - ./infra/logging/alloy/config.alloy:/etc/alloy/config.alloy:ro
      - /var/run/docker.sock:/var/run/docker.sock:ro
    depends_on:
      loki: { condition: service_started }
```

在文件末尾 `volumes:` 增加：

```yaml
  loki-data:
```

- [ ] **Step 4: 写运维说明**

`infra/logging/README.md`：

```markdown
# 日志采集（Loki + Alloy）

- `loki/`：Loki 单机配置，文件系统存储，保留 168 小时；不发布宿主端口。
- `alloy/`：通过只读 `/var/run/docker.sock` 发现全部容器，按 compose service 打 `service` 标签并推送 Loki。
- 启动：`docker compose up -d loki alloy`
- 排查：`docker compose logs -f loki alloy`
- 容量：数据在命名卷 `loki-data`；需要缩短保留期时改 `limits_config.retention_period` 后重启 Loki。
- 安全：`docker.sock` 只读挂载；不要把 Loki 端口发布到宿主机或公网。
```

- [ ] **Step 5: 校验 Compose 语法**

Run:

```bash
docker compose config --quiet
```

Expected: 无输出、退出码 0。

- [ ] **Step 6: 启动并确认 Loki / Alloy 正常**

Run:

```bash
docker compose up -d loki alloy
docker compose ps loki alloy
docker compose logs --tail=40 loki
docker compose logs --tail=40 alloy
```

Expected: `loki` / `alloy` 均为 `running`；Loki 日志出现启动完成/`Loki started` 类信息；Alloy 无配置解析错误。

- [ ] **Step 7: 提交（不推送）**

```bash
git add infra/logging docker-compose.yml
git commit -m "feat(observability): 增加 Loki 与 Alloy 日志采集"
```

---

### Task 3: 查询参数、LogQL 构造与响应模型

**Files:**
- Modify: `server/src/main/java/com/shijiangtai/shared/domain/ErrorCode.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LogQueryProperties.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LogQuery.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LogQlBuilder.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LokiQueryPort.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LogEntryView.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LogQueryResponse.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LogQueryService.java`
- Test: `server/src/test/java/com/shijiangtai/shared/observability/LogQlBuilderTest.java`
- Test: `server/src/test/java/com/shijiangtai/shared/observability/LogQueryServiceTest.java`

**Interfaces:**
- Consumes: `ErrorCode`、`DomainException`
- Produces:
  - `LogQueryService.query(List<String> services, List<String> levels, String traceId, String keyword, String from, String to, Integer limit, String direction) → LogQueryResponse`
  - `LogQueryResponse(List<LogEntryView> entries, boolean hasMore, Instant nextTo)`
  - `LokiQueryPort.queryRange(String logql, Instant from, Instant to, int limit, boolean backward) → List<LokiQueryPort.LokiEntry>`
  - `LogQueryProperties(String baseUrl, Duration timeout, Duration maxRange, Integer maxLimit, List<String> allowedServices, List<String> defaultServices)`

- [ ] **Step 1: 写失败的 LogQL 构造测试**

`server/src/test/java/com/shijiangtai/shared/observability/LogQlBuilderTest.java`：

```java
package com.shijiangtai.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class LogQlBuilderTest {

    private static LogQuery query(List<String> levels, String traceId, String keyword) {
        return new LogQuery(
                List.of("app", "ai"),
                levels,
                traceId,
                keyword,
                Instant.parse("2026-12-14T09:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"),
                200,
                true);
    }

    @Test
    void buildsServiceSelectorAndTraceFilter() {
        String logql = LogQlBuilder.build(query(List.of(), "abc-123", null));

        assertThat(logql).startsWith("{service=~\"^(app|ai)$\"}");
        assertThat(logql).contains("|~ \"(trace_id|request_id)=abc-123\"");
    }

    @Test
    void escapesKeywordQuotesAndBackslashes() {
        String logql = LogQlBuilder.build(query(List.of(), null, "a\"b\\c"));

        assertThat(logql).contains("|= \"a\\\"b\\\\c\"");
    }

    @Test
    void addsLevelRegexOnlyWhenLevelsPresent() {
        assertThat(LogQlBuilder.build(query(List.of(), null, null)))
                .doesNotContain("DEBUG|INFO");

        assertThat(LogQlBuilder.build(query(List.of("WARN", "ERROR"), null, null)))
                .contains("|~ \"\\\\s(WARN|ERROR)\\\\s\"");
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run:

```bash
./gradlew test --tests 'com.shijiangtai.shared.observability.LogQlBuilderTest'
```

Windows 无 Gradle 时用 Compose：

```bash
docker compose --profile test run --rm test gradle test --tests 'com.shijiangtai.shared.observability.LogQlBuilderTest' --console=plain
```

Expected: 编译失败（`LogQuery` / `LogQlBuilder` 不存在）。

- [ ] **Step 3: 增加错误码**

在 `ErrorCode` 的 `SEARCH_UNAVAILABLE(503)` 附近加入：

```java
    INVALID_ARGUMENT(400),
    LOG_STORE_BAD_RESPONSE(502),
    LOG_STORE_UNAVAILABLE(503),
```

- [ ] **Step 4: 写查询模型与配置**

`LogQuery.java`：

```java
package com.shijiangtai.shared.observability;

import java.time.Instant;
import java.util.List;

public record LogQuery(
        List<String> services,
        List<String> levels,
        String traceId,
        String keyword,
        Instant from,
        Instant to,
        int limit,
        boolean backward) {
}
```

`LogQueryProperties.java`：

```java
package com.shijiangtai.shared.observability;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.log-query")
public record LogQueryProperties(
        String baseUrl,
        Duration timeout,
        Duration maxRange,
        Integer maxLimit,
        List<String> allowedServices,
        List<String> defaultServices) {

    private static final List<String> BUILT_IN_ALLOWED = List.of(
            "app", "ai", "eval-worker", "nginx",
            "postgres", "redis", "minio", "elasticsearch",
            "kafka", "connect", "search-indexer");
    private static final List<String> BUILT_IN_DEFAULT = List.of("app", "ai", "eval-worker", "nginx");

    public LogQueryProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "http://localhost:3100" : baseUrl;
        timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
        maxRange = maxRange == null ? Duration.ofDays(7) : maxRange;
        maxLimit = maxLimit == null || maxLimit <= 0 ? 1000 : maxLimit;
        allowedServices = allowedServices == null || allowedServices.isEmpty()
                ? BUILT_IN_ALLOWED
                : List.copyOf(allowedServices);
        defaultServices = defaultServices == null || defaultServices.isEmpty()
                ? BUILT_IN_DEFAULT
                : List.copyOf(defaultServices);
    }
}
```

`LokiQueryPort.java`：

```java
package com.shijiangtai.shared.observability;

import java.time.Instant;
import java.util.List;

public interface LokiQueryPort {

    List<LokiEntry> queryRange(String logql, Instant from, Instant to, int limit, boolean backward);

    record LokiEntry(Instant timestamp, String service, String stream, String line) {
    }
}
```

`LogEntryView.java`：

```java
package com.shijiangtai.shared.observability;

import java.time.Instant;

public record LogEntryView(
        Instant timestamp,
        String service,
        String stream,
        String level,
        String traceId,
        String message) {
}
```

`LogQueryResponse.java`：

```java
package com.shijiangtai.shared.observability;

import java.time.Instant;
import java.util.List;

public record LogQueryResponse(
        List<LogEntryView> entries,
        boolean hasMore,
        Instant nextTo) {
}
```

- [ ] **Step 5: 写 LogQL 构造器**

`LogQlBuilder.java`：

```java
package com.shijiangtai.shared.observability;

import java.util.stream.Collectors;

final class LogQlBuilder {

    private LogQlBuilder() {
    }

    static String build(LogQuery query) {
        String services = query.services().stream()
                .map(service -> service.replaceAll("[^a-z0-9-]", ""))
                .collect(Collectors.joining("|"));
        StringBuilder logql = new StringBuilder("{service=~\"^(").append(services).append(")$\"}");
        if (query.traceId() != null) {
            logql.append(" |~ \"(trace_id|request_id)=")
                    .append(regexEscape(query.traceId()))
                    .append("\"");
        }
        if (query.keyword() != null) {
            logql.append(" |= \"").append(lineEscape(query.keyword())).append("\"");
        }
        if (!query.levels().isEmpty()) {
            logql.append(" |~ \"\\\\s(")
                    .append(String.join("|", query.levels()))
                    .append(")\\\\s\"");
        }
        return logql.toString();
    }

    /** trace_id 已限制字符集；转义 RE2 中有含义的 \ 与 .。 */
    private static String regexEscape(String value) {
        return value.replace("\\", "\\\\").replace(".", "\\.");
    }

    /** LogQL 行过滤是带引号的字面量：先转义反斜杠，再转义引号。 */
    private static String lineEscape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
```

- [ ] **Step 6: 写 LogQueryService**

`LogQueryService.java`：

```java
package com.shijiangtai.shared.observability;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class LogQueryService {

    static final Set<String> ALLOWED_LEVELS = Set.of("DEBUG", "INFO", "WARN", "ERROR");
    static final int DEFAULT_LIMIT = 200;

    private static final Pattern TRACE_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final Pattern LEVEL = Pattern.compile("\\s(DEBUG|INFO|WARN|ERROR)\\s");
    private static final Pattern TRACE = Pattern.compile("(?:trace_id|request_id)=([A-Za-z0-9._-]{1,64})");

    private final LokiQueryPort loki;
    private final LogQueryProperties properties;
    private final Clock clock;

    public LogQueryService(LokiQueryPort loki, LogQueryProperties properties) {
        this(loki, properties, Clock.systemUTC());
    }

    LogQueryService(LokiQueryPort loki, LogQueryProperties properties, Clock clock) {
        this.loki = loki;
        this.properties = properties;
        this.clock = clock;
    }

    public LogQueryResponse query(
            List<String> services,
            List<String> levels,
            String traceId,
            String keyword,
            String from,
            String to,
            Integer limit,
            String direction) {
        LogQuery query = normalize(services, levels, traceId, keyword, from, to, limit, direction);
        List<LogEntryView> entries = new ArrayList<>();
        List<LokiQueryPort.LokiEntry> raw = loki.queryRange(
                LogQlBuilder.build(query), query.from(), query.to(), query.limit(), query.backward());
        for (LokiQueryPort.LokiEntry entry : raw) {
            entries.add(toView(entry));
        }
        entries.sort(query.backward()
                ? (left, right) -> right.timestamp().compareTo(left.timestamp())
                : (left, right) -> left.timestamp().compareTo(right.timestamp()));

        // backward 排序后最后一条最旧；forward 排序后最后一条最新。
        Instant nextTo = entries.isEmpty()
                ? null
                : entries.get(entries.size() - 1).timestamp();
        return new LogQueryResponse(entries, raw.size() >= query.limit(), nextTo);
    }

    private LogQuery normalize(
            List<String> services,
            List<String> levels,
            String traceId,
            String keyword,
            String from,
            String to,
            Integer limit,
            String direction) {
        Instant now = clock.instant();

        List<String> normalizedServices = distinct(services);
        if (normalizedServices.isEmpty()) {
            normalizedServices = properties.defaultServices();
        }
        for (String service : normalizedServices) {
            if (!properties.allowedServices().contains(service)) {
                throw new DomainException(ErrorCode.INVALID_ARGUMENT, "未知服务: " + service);
            }
        }

        List<String> normalizedLevels = distinct(levels).stream()
                .map(level -> level.toUpperCase(Locale.ROOT))
                .toList();
        for (String level : normalizedLevels) {
            if (!ALLOWED_LEVELS.contains(level)) {
                throw new DomainException(ErrorCode.INVALID_ARGUMENT, "未知级别: " + level);
            }
        }
        if (normalizedLevels.size() == ALLOWED_LEVELS.size()) {
            normalizedLevels = List.of();
        }

        String normalizedTrace = traceId == null || traceId.isBlank() ? null : traceId.trim();
        if (normalizedTrace != null && !TRACE_ID.matcher(normalizedTrace).matches()) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "trace_id 格式非法");
        }

        String normalizedKeyword = keyword == null ? null : CONTROL.matcher(keyword.trim()).replaceAll("");
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        if (normalizedKeyword != null && normalizedKeyword.length() > 200) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "keyword 过长");
        }

        Instant toInstant = to == null || to.isBlank() ? now : parseInstant(to, "to");
        Instant fromInstant = from == null || from.isBlank()
                ? toInstant.minus(Duration.ofHours(1))
                : parseInstant(from, "from");
        if (!fromInstant.isBefore(toInstant)) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "from 必须早于 to");
        }
        if (Duration.between(fromInstant, toInstant).compareTo(properties.maxRange()) > 0) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "时间范围不能超过 7 天");
        }
        if (toInstant.isAfter(now.plus(Duration.ofMinutes(1)))) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "to 不能晚于当前时间");
        }

        int effectiveLimit = limit == null
                ? DEFAULT_LIMIT
                : Math.max(1, Math.min(limit, properties.maxLimit()));
        boolean backward = direction == null || direction.isBlank()
                || "backward".equalsIgnoreCase(direction);
        if (!backward && !"forward".equalsIgnoreCase(direction)) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, "direction 只能是 backward / forward");
        }

        return new LogQuery(
                normalizedServices,
                normalizedLevels,
                normalizedTrace,
                normalizedKeyword,
                fromInstant,
                toInstant,
                effectiveLimit,
                backward);
    }

    private static Instant parseInstant(String value, String field) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException exception) {
            throw new DomainException(ErrorCode.INVALID_ARGUMENT, field + " 时间格式非法");
        }
    }

    private static List<String> distinct(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return List.copyOf(new LinkedHashSet<>(values.stream()
                .filter(value -> value != null && !value.isBlank())
                .map(String::trim)
                .toList()));
    }

    private static LogEntryView toView(LokiQueryPort.LokiEntry entry) {
        String level = null;
        Matcher levelMatcher = LEVEL.matcher(entry.line());
        if (levelMatcher.find()) {
            level = levelMatcher.group(1);
        }
        String trace = null;
        Matcher traceMatcher = TRACE.matcher(entry.line());
        if (traceMatcher.find()) {
            trace = traceMatcher.group(1);
        }
        return new LogEntryView(
                entry.timestamp(), entry.service(), entry.stream(), level, trace, entry.line());
    }
}
```

- [ ] **Step 7: 写 LogQueryService 测试**

`server/src/test/java/com/shijiangtai/shared/observability/LogQueryServiceTest.java`：

```java
package com.shijiangtai.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shijiangtai.shared.domain.DomainException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class LogQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final LokiQueryPort loki = mock(LokiQueryPort.class);
    private final LogQueryService service = new LogQueryService(
            loki,
            new LogQueryProperties(
                    "http://loki:3100", Duration.ofSeconds(3), Duration.ofDays(7), 1000, null, null),
            CLOCK);

    @Test
    void appliesDefaultsAndMapsEntries() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(
                        NOW.minusSeconds(5), "app", "stdout",
                        "2026-12-14 09:59:55.000 INFO [t] [trace_id=abc123] http_request")));

        LogQueryResponse response = service.query(null, null, null, null, null, null, null, null);

        assertThat(response.entries()).hasSize(1);
        assertThat(response.entries().get(0).level()).isEqualTo("INFO");
        assertThat(response.entries().get(0).traceId()).isEqualTo("abc123");
        assertThat(response.hasMore()).isFalse();

        ArgumentCaptor<String> logql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(loki).queryRange(
                logql.capture(), any(), any(), anyInt(), anyBoolean());
        assertThat(logql.getValue()).startsWith("{service=~\"^(app|ai|eval-worker|nginx)$\"}");
    }

    @Test
    void allLevelsOmitsLevelFilter() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

        service.query(List.of("app"), List.of("DEBUG", "INFO", "WARN", "ERROR"), null, null, null, null, 10, null);

        ArgumentCaptor<String> logql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(loki).queryRange(logql.capture(), any(), any(), anyInt(), anyBoolean());
        assertThat(logql.getValue()).doesNotContain("DEBUG|INFO");
    }

    @Test
    void rejectsUnknownService() {
        assertThatThrownBy(() -> service.query(List.of("evil"), null, null, null, null, null, null, null))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("未知服务");
    }

    @Test
    void rejectsTraceIdWithIllegalCharacters() {
        assertThatThrownBy(() -> service.query(null, null, "abc def", null, null, null, null, null))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("trace_id");
    }

    @Test
    void rejectsRangeLongerThanSevenDays() {
        assertThatThrownBy(() -> service.query(
                null, null, null, null,
                "2026-12-01T00:00:00Z", "2026-12-14T00:00:00Z", null, null))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("7 天");
    }

    @Test
    void clampsLimitToOneThousand() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

        service.query(null, null, null, null, null, null, 99_999, null);

        org.mockito.Mockito.verify(loki).queryRange(anyString(), any(), any(), org.mockito.ArgumentMatchers.eq(1000), anyBoolean());
    }

    @Test
    void stripsControlCharactersFromKeyword() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of());

        service.query(null, null, null, "a\nb", null, null, null, null);

        ArgumentCaptor<String> logql = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(loki).queryRange(logql.capture(), any(), any(), anyInt(), anyBoolean());
        assertThat(logql.getValue()).contains("|= \"ab\"");
    }

    @Test
    void sortsNewestFirstAndReturnsOldestAsNextTo() {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(NOW.minusSeconds(60), "app", "stdout", "older"),
                new LokiQueryPort.LokiEntry(NOW.minusSeconds(5), "app", "stdout", "newer")));

        LogQueryResponse response = service.query(null, null, null, null, null, null, null, null);

        assertThat(response.entries()).extracting(LogEntryView::message)
                .containsExactly("newer", "older");
        assertThat(response.nextTo()).isEqualTo(NOW.minusSeconds(60));
    }
}
```

- [ ] **Step 8: 运行定向测试**

Run:

```bash
./gradlew test --tests 'com.shijiangtai.shared.observability.*'
```

或：

```bash
docker compose --profile test run --rm test gradle test --tests 'com.shijiangtai.shared.observability.*' --console=plain
```

Expected: `LogQlBuilderTest` 与 `LogQueryServiceTest` 全部 PASS。

- [ ] **Step 9: 提交（不推送）**

```bash
git add server/src/main/java/com/shijiangtai/shared/domain/ErrorCode.java server/src/main/java/com/shijiangtai/shared/observability server/src/test/java/com/shijiangtai/shared/observability
git commit -m "feat(observability): 增加日志查询参数与 LogQL 构造"
```

---

### Task 4: Loki HTTP 适配器

**Files:**
- Create: `server/src/main/java/com/shijiangtai/shared/observability/LokiClient.java`
- Create: `server/src/main/java/com/shijiangtai/shared/observability/ObservabilityConfig.java`
- Modify: `server/src/main/resources/application.yml`
- Modify: `docker-compose.yml`（app 环境变量 `LOKI_URL`）
- Test: `server/src/test/java/com/shijiangtai/shared/observability/LokiClientTest.java`

**Interfaces:**
- Consumes: `LokiQueryPort`、`LogQueryProperties`、`ErrorCode`
- Produces: Spring bean `LokiQueryPort`（实现 `LokiClient`）、`RestClient` bean 名称 `lokiRestClient`

- [ ] **Step 1: 写失败的适配器测试**

`server/src/test/java/com/shijiangtai/shared/observability/LokiClientTest.java`：

```java
package com.shijiangtai.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class LokiClientTest {

    private static final String BODY = """
            {"status":"success","data":{"resultType":"streams","result":[
              {"stream":{"service":"app","stream":"stdout"},
               "values":[["1765696800000000000","2026-12-14 10:00:00.000 INFO [t] [trace_id=abc] hello"]]}
            ]}}
            """;

    @Test
    void parsesLokiStreams() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://loki.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LokiClient client = new LokiClient(builder.build(), JsonMapper.builder().build());

        server.expect(requestTo(org.hamcrest.Matchers.startsWith(
                        "http://loki.test/loki/api/v1/query_range")))
                .andRespond(withSuccess(BODY, MediaType.APPLICATION_JSON));

        List<LokiQueryPort.LokiEntry> entries = client.queryRange(
                "{service=~\"app\"}", Instant.parse("2026-12-14T09:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), 200, true);

        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).service()).isEqualTo("app");
        assertThat(entries.get(0).stream()).isEqualTo("stdout");
        assertThat(entries.get(0).line()).contains("trace_id=abc");
        server.verify();
    }

    @Test
    void mapsNon2xxToUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://loki.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LokiClient client = new LokiClient(builder.build(), JsonMapper.builder().build());

        server.expect(requestTo(org.hamcrest.Matchers.startsWith(
                        "http://loki.test/loki/api/v1/query_range")))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> client.queryRange(
                "{service=~\"app\"}", Instant.parse("2026-12-14T09:00:00Z"),
                Instant.parse("2026-12-14T10:00:00Z"), 200, true))
                .isInstanceOf(DomainException.class)
                .extracting(exception -> ((DomainException) exception).code())
                .isEqualTo(ErrorCode.LOG_STORE_UNAVAILABLE);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run:

```bash
./gradlew test --tests 'com.shijiangtai.shared.observability.LokiClientTest'
```

Expected: 编译失败（`LokiClient` 不存在）。

- [ ] **Step 3: 写 LokiClient**

`LokiClient.java`：

```java
package com.shijiangtai.shared.observability;

import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class LokiClient implements LokiQueryPort {

    private final RestClient client;
    private final ObjectMapper json;

    public LokiClient(
            @Qualifier("lokiRestClient") RestClient client,
            ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    @Override
    public List<LokiEntry> queryRange(
            String logql, Instant from, Instant to, int limit, boolean backward) {
        URI uri = UriComponentsBuilder.fromPath("/loki/api/v1/query_range")
                .queryParam("query", logql)
                .queryParam("start", toNanos(from))
                .queryParam("end", toNanos(to))
                .queryParam("limit", limit)
                .queryParam("direction", backward ? "backward" : "forward")
                .encode()
                .build()
                .toUri();

        String body;
        try {
            body = client.get().uri(uri).retrieve().body(String.class);
        } catch (RestClientException exception) {
            throw new DomainException(ErrorCode.LOG_STORE_UNAVAILABLE, "日志服务暂不可用");
        }
        if (body == null || body.isBlank()) {
            throw new DomainException(ErrorCode.LOG_STORE_BAD_RESPONSE, "日志服务返回空响应");
        }
        try {
            return parse(body);
        } catch (RuntimeException exception) {
            throw new DomainException(ErrorCode.LOG_STORE_BAD_RESPONSE, "日志服务返回异常");
        }
    }

    private List<LokiEntry> parse(String body) {
        JsonNode root = json.readTree(body);
        JsonNode results = root.path("data").path("result");
        if (!results.isArray()) {
            throw new IllegalStateException("Loki result is not an array");
        }
        List<LokiEntry> entries = new ArrayList<>();
        for (JsonNode streamNode : results) {
            String service = streamNode.path("stream").path("service").asString("unknown");
            String stream = streamNode.path("stream").path("stream").asString("stdout");
            for (JsonNode value : streamNode.path("values")) {
                long nanos = Long.parseLong(value.get(0).asString());
                entries.add(new LokiEntry(
                        Instant.ofEpochSecond(0, nanos), service, stream, value.get(1).asString()));
            }
        }
        return entries;
    }

    private static long toNanos(Instant instant) {
        return Math.addExact(
                Math.multiplyExact(instant.getEpochSecond(), 1_000_000_000L),
                instant.getNano());
    }
}
```

- [ ] **Step 4: 写 RestClient 配置**

`ObservabilityConfig.java`：

```java
package com.shijiangtai.shared.observability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class ObservabilityConfig {

    @Bean
    RestClient lokiRestClient(LogQueryProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeout = (int) Math.max(1,
                Math.min(Integer.MAX_VALUE, properties.timeout().toMillis()));
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        return RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .build();
    }
}
```

- [ ] **Step 5: 增加配置**

`server/src/main/resources/application.yml` 在 `m3.storage` 之前或文件末尾加入：

```yaml
app:
  log-query:
    base-url: ${LOKI_URL:http://localhost:3100}
    timeout: ${LOG_QUERY_TIMEOUT:PT3S}
    max-range: PT168H
    max-limit: 1000
    allowed-services:
      - app
      - ai
      - eval-worker
      - nginx
      - postgres
      - redis
      - minio
      - elasticsearch
      - kafka
      - connect
      - search-indexer
    default-services:
      - app
      - ai
      - eval-worker
      - nginx
```

`docker-compose.yml` 的 `app.environment` 增加：

```yaml
      LOKI_URL: http://loki:3100
```

- [ ] **Step 6: 运行定向测试**

Run:

```bash
./gradlew test --tests 'com.shijiangtai.shared.observability.LokiClientTest'
```

Expected: 2 tests PASS。

- [ ] **Step 7: 提交（不推送）**

```bash
git add server/src/main/java/com/shijiangtai/shared/observability server/src/test/java/com/shijiangtai/shared/observability server/src/main/resources/application.yml docker-compose.yml
git commit -m "feat(observability): 接入 Loki 查询客户端"
```

---

### Task 5: 管理端接口、权限迁移与集成测试

**Files:**
- Create: `server/src/main/java/com/shijiangtai/shared/observability/AdminLogController.java`
- Create: `server/src/main/resources/db/migration/V25__m1_admin_logs_permission.sql`
- Test: `server/src/test/java/com/shijiangtai/shared/observability/AdminLogIT.java`

**Interfaces:**
- Consumes: `LogQueryService`、`LogQueryResponse`、`admin:logs` 权限
- Produces: `GET /api/v1/admin/logs`，参数 `service` / `level` / `trace_id` / `keyword` / `from` / `to` / `limit` / `direction`

- [ ] **Step 1: 先确认 V25 未被占用**

Run:

```bash
ls server/src/main/resources/db/migration | sort -V | tail -5
```

Expected: 最大版本为 `V24`。若已有 `V25`，本任务改用下一个空闲版本，并同步修改 spec。

- [ ] **Step 2: 写权限迁移**

`server/src/main/resources/db/migration/V25__m1_admin_logs_permission.sql`：

```sql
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
```

- [ ] **Step 3: 写控制器**

`AdminLogController.java`：

```java
package com.shijiangtai.shared.observability;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/logs")
public class AdminLogController {

    private final LogQueryService service;

    public AdminLogController(LogQueryService service) {
        this.service = service;
    }

    @GetMapping
    public LogQueryResponse query(
            @RequestParam(name = "service", required = false) List<String> service,
            @RequestParam(name = "level", required = false) List<String> level,
            @RequestParam(name = "trace_id", required = false) String traceId,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "direction", required = false) String direction) {
        return service.query(service, level, traceId, keyword, from, to, limit, direction);
    }
}
```

- [ ] **Step 4: 写集成测试**

`AdminLogIT.java`：

```java
package com.shijiangtai.shared.observability;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.shijiangtai.m3classroom.persistence.PostgresIntegrationTest;
import com.shijiangtai.shared.domain.DomainException;
import com.shijiangtai.shared.domain.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
class AdminLogIT extends PostgresIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LokiQueryPort loki;

    @Test
    void adminCanQueryLogsWithSnakeCaseFields() throws Exception {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(
                new LokiQueryPort.LokiEntry(
                        Instant.parse("2026-12-14T09:59:00Z"), "app", "stdout",
                        "2026-12-14 09:59:00.000 INFO [t] [trace_id=older] http_request status=200"),
                new LokiQueryPort.LokiEntry(
                        Instant.parse("2026-12-14T10:00:00Z"), "app", "stdout",
                        "2026-12-14 10:00:00.000 INFO [t] [trace_id=abc123] http_request status=200")));
        String token = register("admin", unique("日志管理员"));

        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].service").value("app"))
                .andExpect(jsonPath("$.entries[0].level").value("INFO"))
                .andExpect(jsonPath("$.entries[0].trace_id").value("abc123"))
                .andExpect(jsonPath("$.entries[0].timestamp").value("2026-12-14T10:00:00Z"))
                .andExpect(jsonPath("$.next_to").value("2026-12-14T09:59:00Z"))
                .andExpect(jsonPath("$.has_more").value(false));
    }

    @Test
    void teacherAndStudentAreForbidden() throws Exception {
        String teacher = register("teacher", unique("日志教师"));
        String student = register("student", unique("日志学生"));

        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + teacher))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + student))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/admin/logs")).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidServiceReturnsBadRequest() throws Exception {
        String token = register("admin", unique("日志参数"));

        mockMvc.perform(get("/api/v1/admin/logs")
                        .param("service", "evil")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ARGUMENT"));
    }

    @Test
    void lokiFailureMapsToServiceUnavailable() throws Exception {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean()))
                .thenThrow(new DomainException(ErrorCode.LOG_STORE_UNAVAILABLE, "日志服务暂不可用"));
        String token = register("admin", unique("日志故障"));

        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("LOG_STORE_UNAVAILABLE"));
    }

    @Test
    void badLokiResponseMapsToBadGateway() throws Exception {
        when(loki.queryRange(anyString(), any(), any(), anyInt(), anyBoolean()))
                .thenThrow(new DomainException(ErrorCode.LOG_STORE_BAD_RESPONSE, "日志服务返回异常"));
        String token = register("admin", unique("日志解析"));

        mockMvc.perform(get("/api/v1/admin/logs").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("LOG_STORE_BAD_RESPONSE"));
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 6);
    }

    private String register(String type, String username) throws Exception {
        String body = switch (type) {
            case "student" -> """
                    {"account_type":"student","username":"%s","password":"%s",
                     "school_id":"00000000-0000-0000-0000-000000000001",
                     "class_id":"00000000-0000-0000-0000-000000000200"}
                    """.formatted(username, PASSWORD);
            case "teacher" -> """
                    {"account_type":"teacher","username":"%s","password":"%s",
                     "school_id":"00000000-0000-0000-0000-000000000001",
                     "major_ids":["00000000-0000-0000-0000-000000000300"]}
                    """.formatted(username, PASSWORD);
            default -> """
                    {"account_type":"admin","username":"%s","password":"%s"}
                    """.formatted(username, PASSWORD);
        };
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }
}
```

- [ ] **Step 5: 运行测试**

Run:

```bash
docker compose --profile test run --rm test \
  gradle test --tests 'com.shijiangtai.shared.observability.*' --console=plain
```

Expected: `AdminLogIT` 5 tests + 单元测试全部 PASS；迁移 `V25` 成功写入权限。

- [ ] **Step 6: 提交（不推送）**

```bash
git add server/src/main/java/com/shijiangtai/shared/observability/AdminLogController.java \
  server/src/main/resources/db/migration/V25__m1_admin_logs_permission.sql \
  server/src/test/java/com/shijiangtai/shared/observability/AdminLogIT.java
git commit -m "feat(observability): 增加管理员日志查询接口"
```

---

### Task 6: 前端日志 API 与合并工具

**Files:**
- Create: `frontend/src/api/logs.ts`
- Create: `frontend/src/views/admin/logsMerge.ts`
- Test: `frontend/src/api/logs.spec.ts`
- Test: `frontend/src/views/admin/logsMerge.spec.ts`

**Interfaces:**
- Consumes: `authClient`（`frontend/src/api/auth.ts`）
- Produces:
  - `queryLogs(params: LogQueryParams): Promise<LogQueryResult>`
  - `toSearchParams(params: LogQueryParams): URLSearchParams`
  - `mergeEntries(existing, incoming, max): LogEntryView[]`
  - `entryKey(entry): string`

- [ ] **Step 1: 写失败的 API 测试**

`frontend/src/api/logs.spec.ts`：

```ts
import { expect, it } from 'vitest'
import type { InternalAxiosRequestConfig } from 'axios'
import { authClient } from './auth'
import { queryLogs, toSearchParams } from './logs'

it('serializes repeated service and level params', () => {
  const search = toSearchParams({
    service: ['app', 'ai'],
    level: ['WARN', 'ERROR'],
    trace_id: 'abc-123',
    limit: 50,
  })

  expect(search.getAll('service')).toEqual(['app', 'ai'])
  expect(search.getAll('level')).toEqual(['WARN', 'ERROR'])
  expect(search.get('trace_id')).toBe('abc-123')
  expect(search.get('limit')).toBe('50')
})

it('queries /admin/logs and returns the body', async () => {
  const seen: InternalAxiosRequestConfig[] = []
  const payload = { entries: [], has_more: false, next_to: null }
  authClient.defaults.adapter = async (config) => {
    seen.push(config)
    return { data: payload, status: 200, statusText: 'OK', headers: {}, config }
  }

  const result = await queryLogs({ service: ['app'], limit: 10 })

  expect(seen).toHaveLength(1)
  expect(seen[0]!.method).toBe('get')
  expect(seen[0]!.url).toBe('/admin/logs')
  expect((seen[0]!.params as URLSearchParams).get('service')).toBe('app')
  expect(result).toEqual(payload)
})
```

- [ ] **Step 2: 写失败的合并工具测试**

`frontend/src/views/admin/logsMerge.spec.ts`：

```ts
import { expect, it } from 'vitest'
import { countNewEntries, entryKey, mergeEntries } from './logsMerge'
import type { LogEntryView } from '../../api/logs'

function entry(overrides: Partial<LogEntryView> = {}): LogEntryView {
  return {
    timestamp: '2026-12-14T10:00:00Z',
    service: 'app',
    stream: 'stdout',
    level: 'INFO',
    trace_id: 'abc',
    message: 'hello',
    ...overrides,
  }
}

it('deduplicates by timestamp, service and message', () => {
  const merged = mergeEntries([entry()], [entry(), entry({ message: 'world' })])

  expect(merged).toHaveLength(2)
  expect(entryKey(merged[0]!)).toContain('2026-12-14T10:00:00Z')
})

it('sorts newest first and caps the list', () => {
  const merged = mergeEntries(
    [entry({ timestamp: '2026-12-14T09:00:00Z' })],
    [entry({ timestamp: '2026-12-14T11:00:00Z' })],
    1,
  )

  expect(merged).toHaveLength(1)
  expect(merged[0]!.timestamp).toBe('2026-12-14T11:00:00Z')
})

it('counts only entries not already present', () => {
  const existing = [entry()]
  const incoming = [entry(), entry({ timestamp: '2026-12-14T10:00:05Z' })]

  expect(countNewEntries(existing, incoming)).toBe(1)
})
```

- [ ] **Step 3: 运行测试确认失败**

Run:

```bash
cd frontend && npm test -- --run src/api/logs.spec.ts src/views/admin/logsMerge.spec.ts
```

Expected: 模块不存在导致失败。

- [ ] **Step 4: 写 API 模块**

`frontend/src/api/logs.ts`：

```ts
import { authClient } from './auth'

export type LogLevel = 'DEBUG' | 'INFO' | 'WARN' | 'ERROR'

export interface LogEntryView {
  timestamp: string
  service: string
  stream: string
  level: LogLevel | null
  trace_id: string | null
  message: string
}

export interface LogQueryParams {
  service?: string[]
  level?: LogLevel[]
  trace_id?: string
  keyword?: string
  from?: string
  to?: string
  limit?: number
  direction?: 'backward' | 'forward'
}

export interface LogQueryResult {
  entries: LogEntryView[]
  has_more: boolean
  next_to: string | null
}

export function toSearchParams(params: LogQueryParams): URLSearchParams {
  const search = new URLSearchParams()
  params.service?.forEach((value) => search.append('service', value))
  params.level?.forEach((value) => search.append('level', value))
  if (params.trace_id) {
    search.set('trace_id', params.trace_id)
  }
  if (params.keyword) {
    search.set('keyword', params.keyword)
  }
  if (params.from) {
    search.set('from', params.from)
  }
  if (params.to) {
    search.set('to', params.to)
  }
  if (params.limit != null) {
    search.set('limit', String(params.limit))
  }
  if (params.direction) {
    search.set('direction', params.direction)
  }
  return search
}

export async function queryLogs(params: LogQueryParams): Promise<LogQueryResult> {
  const { data } = await authClient.get<LogQueryResult>('/admin/logs', {
    params: toSearchParams(params),
  })
  return data
}
```

- [ ] **Step 5: 写合并工具**

`frontend/src/views/admin/logsMerge.ts`：

```ts
import type { LogEntryView } from '../../api/logs'

export function entryKey(entry: LogEntryView): string {
  return `${entry.timestamp}|${entry.service}|${entry.message}`
}

export function countNewEntries(existing: LogEntryView[], incoming: LogEntryView[]): number {
  const known = new Set(existing.map(entryKey))
  return incoming.filter((entry) => !known.has(entryKey(entry))).length
}

export function mergeEntries(
  existing: LogEntryView[],
  incoming: LogEntryView[],
  max = 1000,
): LogEntryView[] {
  const seen = new Set<string>()
  const merged: LogEntryView[] = []
  for (const entry of [...incoming, ...existing]) {
    const key = entryKey(entry)
    if (seen.has(key)) {
      continue
    }
    seen.add(key)
    merged.push(entry)
  }
  merged.sort((left, right) => Date.parse(right.timestamp) - Date.parse(left.timestamp))
  return merged.slice(0, max)
}
```

- [ ] **Step 6: 运行测试**

Run:

```bash
cd frontend && npm test -- --run src/api/logs.spec.ts src/views/admin/logsMerge.spec.ts
```

Expected: 4 tests PASS。

- [ ] **Step 7: 提交（不推送）**

```bash
git add frontend/src/api/logs.ts frontend/src/api/logs.spec.ts \
  frontend/src/views/admin/logsMerge.ts frontend/src/views/admin/logsMerge.spec.ts
git commit -m "feat(logs): 增加前端日志查询 API 与合并工具"
```

---

### Task 7: 日志中心页面、路由与导航

**Files:**
- Create: `frontend/src/views/admin/LogsView.vue`
- Modify: `frontend/src/app/router.ts`
- Modify: `frontend/src/layouts/AppShell.vue`
- Test: `frontend/src/views/admin/LogsView.spec.ts`

**Interfaces:**
- Consumes: `queryLogs`、`mergeEntries`、`entryKey`、`authClient` 由 `queryLogs` 内部使用
- Produces: 路由 `/admin/logs`（`admin-logs`）、管理员导航“日志中心”

- [ ] **Step 1: 写页面**

`frontend/src/views/admin/LogsView.vue`：

```vue
<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElOption, ElSelect } from 'element-plus'
import AppDrawer from '../../components/common/AppDrawer.vue'
import EmptyState from '../../components/common/EmptyState.vue'
import ErrorState from '../../components/common/ErrorState.vue'
import LoadingState from '../../components/common/LoadingState.vue'
import { queryLogs } from '../../api/logs'
import type { LogEntryView, LogLevel } from '../../api/logs'
import { countNewEntries, entryKey, mergeEntries } from './logsMerge'

/**
 * 日志中心（16 §11 /admin/logs，仅管理员）：
 * 服务 / 级别 / trace_id / 关键字 / 时间筛选，5 秒轮询，行详情与时间游标加载更早。
 */

const SERVICE_OPTIONS = [
  { value: 'app', label: 'Java app' },
  { value: 'ai', label: 'Python ai' },
  { value: 'eval-worker', label: '评测 worker' },
  { value: 'nginx', label: 'Nginx' },
  { value: 'postgres', label: 'PostgreSQL' },
  { value: 'redis', label: 'Redis' },
  { value: 'minio', label: 'MinIO' },
  { value: 'elasticsearch', label: 'Elasticsearch' },
  { value: 'kafka', label: 'Kafka' },
  { value: 'connect', label: 'Kafka Connect' },
  { value: 'search-indexer', label: 'Search indexer' },
]
const LEVELS: LogLevel[] = ['DEBUG', 'INFO', 'WARN', 'ERROR']
const RANGES = [
  { value: '15m', label: '最近 15 分钟', ms: 15 * 60 * 1000 },
  { value: '1h', label: '最近 1 小时', ms: 60 * 60 * 1000 },
  { value: '6h', label: '最近 6 小时', ms: 6 * 60 * 60 * 1000 },
  { value: '24h', label: '最近 24 小时', ms: 24 * 60 * 60 * 1000 },
  { value: '7d', label: '最近 7 天', ms: 7 * 24 * 60 * 60 * 1000 },
] as const

const services = ref<string[]>(['app', 'ai', 'eval-worker', 'nginx'])
const levels = ref<LogLevel[]>(['DEBUG', 'INFO', 'WARN', 'ERROR'])
const traceId = ref('')
const keyword = ref('')
const range = ref('1h')
const autoRefresh = ref(true)
const paused = ref(false)
const entries = ref<LogEntryView[]>([])
const loading = ref(false)
const loadingOlder = ref(false)
const error = ref('')
const lastRefreshed = ref<Date | null>(null)
const nextTo = ref<string | null>(null)
const pendingNew = ref(0)
const selected = ref<LogEntryView | null>(null)
const drawerOpen = ref(false)
const logPanel = ref<HTMLElement | null>(null)
let timer: number | undefined

function rangeMs(): number {
  return RANGES.find((item) => item.value === range.value)?.ms ?? 60 * 60 * 1000
}

function queryParams(from?: string, to?: string) {
  return {
    service: services.value,
    level: levels.value.length === LEVELS.length ? undefined : levels.value,
    trace_id: traceId.value || undefined,
    keyword: keyword.value || undefined,
    from: from ?? new Date(Date.now() - rangeMs()).toISOString(),
    to: to ?? new Date().toISOString(),
    limit: 200,
  }
}

async function fetchLatest(mode: 'replace' | 'append'): Promise<void> {
  if (mode === 'replace') {
    loading.value = true
    error.value = ''
  }
  try {
    const result = await queryLogs(queryParams())
    if (mode === 'replace') {
      entries.value = result.entries
      pendingNew.value = 0
    } else {
      const freshCount = countNewEntries(entries.value, result.entries)
      const panel = logPanel.value
      const previousHeight = panel?.scrollHeight ?? 0
      const previousTop = panel?.scrollTop ?? 0
      entries.value = mergeEntries(entries.value, result.entries)
      if (previousTop > 24) {
        await nextTick()
        if (panel) {
          panel.scrollTop = previousTop + Math.max(0, panel.scrollHeight - previousHeight)
        }
        if (freshCount > 0) {
          pendingNew.value += freshCount
        }
      }
    }
    nextTo.value = result.next_to
    lastRefreshed.value = new Date()
    error.value = ''
  } catch (cause) {
    error.value = (cause as { message?: string }).message ?? '日志加载失败'
  } finally {
    loading.value = false
  }
}

async function loadOlder(): Promise<void> {
  if (!nextTo.value || loadingOlder.value) {
    return
  }
  loadingOlder.value = true
  try {
    const to = nextTo.value
    const from = new Date(new Date(to).getTime() - rangeMs()).toISOString()
    const result = await queryLogs(queryParams(from, to))
    entries.value = mergeEntries(entries.value, result.entries)
    nextTo.value = result.next_to
  } catch (cause) {
    error.value = (cause as { message?: string }).message ?? '加载更早日志失败'
  } finally {
    loadingOlder.value = false
  }
}

function resetAndLoad(): void {
  entries.value = []
  nextTo.value = null
  pendingNew.value = 0
  void fetchLatest('replace')
}

function openEntry(entry: LogEntryView): void {
  selected.value = entry
  drawerOpen.value = true
}

function onlyTrace(entry: LogEntryView): void {
  if (!entry.trace_id) {
    return
  }
  traceId.value = entry.trace_id
  range.value = '24h'
  drawerOpen.value = false
}

async function copyTrace(): Promise<void> {
  if (selected.value?.trace_id) {
    await navigator.clipboard.writeText(selected.value.trace_id)
  }
}

function jumpToLatest(): void {
  pendingNew.value = 0
  if (logPanel.value) {
    logPanel.value.scrollTop = 0
  }
  void fetchLatest('replace')
}

function onScroll(): void {
  if (logPanel.value && logPanel.value.scrollTop < 24) {
    pendingNew.value = 0
  }
}

function levelClass(level: LogLevel | null): string {
  return level ? `log-row--${level.toLowerCase()}` : 'log-row--raw'
}

function formatTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return date.toLocaleString('zh-CN', { hour12: false })
}

watch([services, levels, traceId, keyword, range], resetAndLoad, { deep: true })

onMounted(() => {
  void fetchLatest('replace')
  timer = window.setInterval(() => {
    if (autoRefresh.value && !paused.value && !drawerOpen.value
        && document.visibilityState === 'visible') {
      void fetchLatest('append')
    }
  }, 5000)
})

onUnmounted(() => {
  window.clearInterval(timer)
})
</script>

<template>
  <div class="page">
    <header class="page-head">
      <div class="page-head__main">
        <p class="eyebrow">ADMIN / 可观测性</p>
        <h1 class="page-title">日志中心</h1>
        <p class="page-lead">统一查看 Java、Python、Nginx 与基础设施容器日志，按服务、级别、trace_id 快速定位。</p>
      </div>
      <div class="head-actions log-status">
        <span class="badge" :class="error ? 'badge--danger' : 'badge--success'">
          {{ error ? '日志服务异常' : '日志服务正常' }}
        </span>
        <span v-if="lastRefreshed" class="field-hint">
          最近刷新 {{ lastRefreshed.toLocaleTimeString('zh-CN', { hour12: false }) }}
        </span>
        <button type="button" class="btn btn--secondary btn--sm" @click="paused = !paused">
          {{ paused ? '继续刷新' : '暂停刷新' }}
        </button>
        <button type="button" class="btn btn--secondary btn--sm" @click="fetchLatest('replace')">
          刷新
        </button>
      </div>
    </header>

    <section class="log-toolbar">
      <label class="field log-field">
        <span class="label">服务</span>
        <ElSelect v-model="services" multiple collapse-tags collapse-tags-tooltip placeholder="选择服务">
          <ElOption v-for="item in SERVICE_OPTIONS" :key="item.value" :label="item.label" :value="item.value" />
        </ElSelect>
      </label>
      <label class="field log-field">
        <span class="label">级别</span>
        <ElSelect v-model="levels" multiple collapse-tags placeholder="全部级别">
          <ElOption v-for="level in LEVELS" :key="level" :label="level" :value="level" />
        </ElSelect>
      </label>
      <label class="field log-field">
        <span class="label">trace_id</span>
        <input v-model.trim="traceId" class="input" placeholder="8f14e45fceea">
      </label>
      <label class="field log-field log-field--wide">
        <span class="label">关键字</span>
        <input v-model.trim="keyword" class="input" placeholder="错误信息 / 路径 / 事件名">
      </label>
      <label class="field log-field log-field--range">
        <span class="label">时间范围</span>
        <select v-model="range" class="input">
          <option v-for="item in RANGES" :key="item.value" :value="item.value">{{ item.label }}</option>
        </select>
      </label>
      <label class="log-auto">
        <input v-model="autoRefresh" type="checkbox"> 自动刷新 5s
      </label>
    </section>

    <section ref="logPanel" class="log-console" @scroll="onScroll">
      <LoadingState v-if="loading && entries.length === 0" text="正在加载日志…" />
      <ErrorState
        v-else-if="error"
        title="日志服务不可用"
        :message="error"
        @retry="fetchLatest('replace')"
      />
      <EmptyState
        v-else-if="entries.length === 0"
        title="暂无日志"
        description="当前时间范围内没有日志。"
        icon="file"
      />
      <div v-else class="log-rows">
        <div
          v-for="entry in entries"
          :key="entryKey(entry)"
          class="log-row"
          :class="levelClass(entry.level)"
          role="button"
          tabindex="0"
          @click="openEntry(entry)"
          @keydown.enter="openEntry(entry)"
          @keydown.space.prevent="openEntry(entry)"
        >
          <span class="log-row__time">{{ formatTime(entry.timestamp) }}</span>
          <span class="log-row__service">{{ entry.service }}</span>
          <span class="log-row__level">{{ entry.level ?? '—' }}</span>
          <button
            v-if="entry.trace_id"
            type="button"
            class="log-row__trace"
            title="只看该 trace"
            @click.stop="onlyTrace(entry)"
          >
            {{ entry.trace_id }}
          </button>
          <span v-else class="log-row__trace">—</span>
          <span class="log-row__message">{{ entry.message }}</span>
        </div>
      </div>

      <div class="log-footer">
        <button type="button" class="btn btn--ghost btn--sm" :disabled="!nextTo || loadingOlder" @click="loadOlder">
          {{ loadingOlder ? '加载中…' : '加载更早' }}
        </button>
        <span class="field-hint">{{ entries.length }} 条</span>
        <button v-if="pendingNew > 0" type="button" class="btn btn--primary btn--sm" @click="jumpToLatest">
          有 {{ pendingNew }} 条新日志，跳到最新
        </button>
      </div>
    </section>

    <AppDrawer v-model="drawerOpen" title="日志详情" :subtitle="selected?.service">
      <div v-if="selected" class="log-detail">
        <dl class="log-detail__meta">
          <div><dt>时间</dt><dd>{{ formatTime(selected.timestamp) }}</dd></div>
          <div><dt>服务</dt><dd>{{ selected.service }}</dd></div>
          <div><dt>输出</dt><dd>{{ selected.stream }}</dd></div>
          <div><dt>级别</dt><dd>{{ selected.level ?? '—' }}</dd></div>
        </dl>
        <div class="log-detail__trace">
          <span class="label">trace_id</span>
          <code>{{ selected.trace_id ?? '—' }}</code>
          <button v-if="selected.trace_id" type="button" class="btn btn--ghost btn--sm" @click="copyTrace">复制</button>
          <button v-if="selected.trace_id" type="button" class="btn btn--secondary btn--sm" @click="onlyTrace(selected)">
            只看该 trace
          </button>
        </div>
        <pre class="log-detail__message">{{ selected.message }}</pre>
      </div>
    </AppDrawer>
  </div>
</template>

<style scoped>
.log-status {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.log-toolbar {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  flex-wrap: wrap;
  margin: 14px 0;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  background: var(--surface);
}

.log-field {
  min-width: 140px;
  gap: 4px;
}

.log-field--wide {
  flex: 1;
  min-width: 200px;
}

.log-field--range {
  min-width: 150px;
}

.log-auto {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding-bottom: 8px;
  color: var(--text-2);
  font-size: 12px;
  white-space: nowrap;
}

.log-console {
  overflow: auto;
  max-height: calc(100vh - 300px);
  border: 1px solid #1f2933;
  border-radius: var(--r-lg);
  background: #10171e;
  color: #d7e0e8;
  font-family: ui-monospace, SFMono-Regular, Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
}

.log-rows {
  min-width: 760px;
}

.log-row {
  display: grid;
  grid-template-columns: 160px 92px 52px 130px minmax(280px, 1fr);
  gap: 8px;
  width: 100%;
  padding: 7px 12px;
  border: 0;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.log-row:hover {
  background: rgba(255, 255, 255, 0.05);
}

.log-row__time,
.log-row__trace {
  overflow: hidden;
  color: #8fa3b5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-row__service {
  color: #7fd1b9;
  font-weight: 600;
}

.log-row__level {
  color: #c9d6e2;
  font-weight: 700;
}

.log-row__trace {
  border: 0;
  background: transparent;
  padding: 0;
  text-align: left;
  text-decoration: underline;
  cursor: pointer;
}

.log-row__message {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.log-row--error .log-row__level { color: #ff7a7a; }
.log-row--warn .log-row__level { color: #ffc857; }
.log-row--info .log-row__level { color: #7fb3ff; }
.log-row--debug .log-row__level { color: #8c98a4; }
.log-row--raw .log-row__level { color: #8c98a4; }

.log-footer {
  position: sticky;
  bottom: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  background: #10171e;
}

.log-detail__meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin: 0 0 14px;
}

.log-detail__meta dt {
  color: var(--text-3);
  font-size: 10px;
}

.log-detail__meta dd {
  margin: 2px 0 0;
  font-size: 12px;
}

.log-detail__trace {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.log-detail__trace code {
  padding: 3px 6px;
  border-radius: 4px;
  background: var(--surface-2);
}

.log-detail__message {
  overflow: auto;
  max-height: 50vh;
  margin: 0;
  padding: 12px;
  border-radius: var(--r-sm);
  background: #10171e;
  color: #d7e0e8;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11.5px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
```

- [ ] **Step 2: 写组件测试**

`frontend/src/views/admin/LogsView.spec.ts`：

```ts
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElSelect } from 'element-plus'
import { beforeEach, expect, it, vi } from 'vitest'
import { queryLogs } from '../../api/logs'
import LogsView from './LogsView.vue'

vi.mock('../../api/logs', () => ({ queryLogs: vi.fn() }))

const mockedQuery = vi.mocked(queryLogs)

function mountPage() {
  return mount(LogsView, { global: { plugins: [ElementPlus] } })
}

beforeEach(() => {
  vi.clearAllMocks()
})

it('renders fetched log entries', async () => {
  mockedQuery.mockResolvedValue({
    entries: [{
      timestamp: '2026-12-14T10:00:00Z',
      service: 'app',
      stream: 'stdout',
      level: 'INFO',
      trace_id: 'abc123',
      message: 'http_request status=200',
    }],
    has_more: false,
    next_to: null,
  })

  const wrapper = mountPage()
  await flushPromises()

  expect(mockedQuery).toHaveBeenCalled()
  expect(wrapper.text()).toContain('http_request status=200')
  expect(wrapper.text()).toContain('abc123')
  wrapper.unmount()
})

it('shows an error state when the query fails', async () => {
  mockedQuery.mockRejectedValue(new Error('日志服务暂不可用'))

  const wrapper = mountPage()
  await flushPromises()

  expect(wrapper.text()).toContain('日志服务暂不可用')
  wrapper.unmount()
})

it('reloads when the service filter changes', async () => {
  mockedQuery.mockResolvedValue({ entries: [], has_more: false, next_to: null })

  const wrapper = mountPage()
  await flushPromises()
  expect(mockedQuery).toHaveBeenCalledTimes(1)

  const serviceSelect = wrapper.findAllComponents(ElSelect)[0]!
  serviceSelect.vm.$emit('update:modelValue', ['ai'])
  await flushPromises()

  expect(mockedQuery).toHaveBeenCalledTimes(2)
  wrapper.unmount()
})
```

- [ ] **Step 3: 加路由**

`frontend/src/app/router.ts` 在 `/admin/teachers` 路由之后加入：

```ts
  {
    path: '/admin/logs',
    name: 'admin-logs',
    component: () => import('../views/admin/LogsView.vue'),
    meta: {
      requiresAuth: true,
      adminOnly: true,
      layout: 'app',
      title: '日志中心',
    },
  },
```

- [ ] **Step 4: 加导航**

`frontend/src/layouts/AppShell.vue` 的 `if (adminOnly)` 块中，`add('/admin/teachers', '教师管理', ['admin'])` 之后加入：

```ts
    add('/admin/logs', '日志中心', ['admin'])
```

- [ ] **Step 5: 运行前端测试与构建**

Run:

```bash
cd frontend && npm test -- --run src/views/admin/LogsView.spec.ts
cd frontend && npm run build
```

Expected: `LogsView.spec.ts` 2 tests PASS；`vue-tsc` 与 Vite 构建成功。

- [ ] **Step 6: 提交（不推送）**

```bash
git add frontend/src/views/admin/LogsView.vue frontend/src/views/admin/LogsView.spec.ts \
  frontend/src/app/router.ts frontend/src/layouts/AppShell.vue
git commit -m "feat(logs): 增加管理员日志中心页面"
```

---

### Task 8: 联调、验收证据与进度

**Files:**
- Create: `docs/team/evidence/2026-12-14-log-visualization.md`
- Modify: `docs/team/02-进度看板.md`
- Test: Compose 联调 + 全量定向测试

**Interfaces:**
- Consumes: 前 7 个任务的全部产物
- Produces: 可复现的验收记录与进度更新

- [ ] **Step 1: 启动完整栈并生成日志**

Run:

```bash
docker compose up -d --build postgres redis minio ai eval-worker app loki alloy
docker compose ps
```

等 app healthy 后，触发一次登录 / 公开接口：

```bash
curl -s http://localhost:8090/actuator/health
curl -s http://localhost:8090/api/v1/public/schools/00000000-0000-0000-0000-000000000001/majors
```

- [ ] **Step 2: 通过管理端接口验证 Loki 已收到多服务日志**

先注册管理员并登录（沿用现有 M1 流程；可用 demo 数据账号），再：

```bash
curl -s -H "Authorization: Bearer <admin-token>" \
  'http://localhost:8090/api/v1/admin/logs?service=app&limit=5'
curl -s -H "Authorization: Bearer <admin-token>" \
  'http://localhost:8090/api/v1/admin/logs?service=postgres&limit=5'
```

Expected: `app` 与 `postgres` 均返回非空 `entries`，说明 Alloy 已按服务采集并推送 Loki；字段为 `trace_id` / `has_more` / `next_to`。

- [ ] **Step 3: 验证权限边界**

```bash
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: Bearer <teacher-token>" \
  'http://localhost:8090/api/v1/admin/logs'
```

Expected: `403`。

- [ ] **Step 4: 页面手工验收**

Run:

```bash
cd frontend && npm run dev
```

管理员登录后打开 `http://localhost:5173/admin/logs`，逐项确认：

- 默认最近 1 小时出现日志；
- 切换服务 / 级别 / 时间范围生效；
- 输入 trace_id 或点击 trace 跳转后只剩该 trace；
- 点击行打开详情并复制 trace_id；
- 等待 5 秒出现新日志且滚动位置不跳；
- “加载更早”可用；
- 停掉 Loki 后页面显示错误，重启后恢复。

- [ ] **Step 5: 写证据文档**

`docs/team/evidence/2026-12-14-log-visualization.md` 记录：

```markdown
# 2026-12-14 日志可视化（系统内日志中心）

## 范围
- 新增 Loki + Alloy 采集；`/admin/logs` 管理员日志中心；`GET /api/v1/admin/logs`；`admin:logs`。

## 验证
- `docker compose config --quiet`：通过
- 后端 `gradle test --tests 'com.shijiangtai.shared.observability.*'`：X passed
- 前端 `npm test -- --run src/api/logs.spec.ts src/views/admin/LogsView.spec.ts`：X passed
- 前端 `npm run build`：通过
- Compose 联调：Loki 收到 app / postgres 日志；管理员接口 200；教师接口 403
- 页面：筛选 / 详情 / 自动刷新 / 加载更早 / Loki 故障态人工确认

## 归属
- M1 / Foundation：infra/logging、shared/observability、application.yml、V25、views/admin、api/logs.ts
- Score/QA：AppShell 导航修改已由用户授权，待追认
- 未改 M2—M7、Python、Nginx
```

把 X 替换为实际通过数。

- [ ] **Step 6: 更新进度看板**

在 `docs/team/02-进度看板.md` 的 M1 行补充“日志可视化”并在历史记录追加一行：

```markdown
| 2026-12-14 | 当前使用者（M1 / Foundation） | M1 / 可观测性 | 新增 Loki + Alloy 容器日志采集与 `/admin/logs` 管理员日志中心：服务 / 级别 / trace_id / 关键字 / 时间筛选、5 秒轮询、行详情、加载更早；新增 `GET /api/v1/admin/logs` 与 `admin:logs`（V25）；AppShell 导航修改经用户授权、待 Score/QA 追认。验证：见 [2026-12-14-log-visualization](evidence/2026-12-14-log-visualization.md) | — |
```

- [ ] **Step 7: 最终回归**

Run:

```bash
docker compose config --quiet
docker compose --profile test run --rm test \
  gradle test --tests 'com.shijiangtai.shared.observability.*' --console=plain
cd frontend && npm test -- --run src/api/logs.spec.ts src/views/admin/logsMerge.spec.ts src/views/admin/LogsView.spec.ts
cd frontend && npm run build
```

Expected: 全部通过；任何失败先修复再提交。

- [ ] **Step 8: 提交（不推送）**

```bash
git add docs/team/evidence/2026-12-14-log-visualization.md docs/team/02-进度看板.md
git commit -m "docs(team): 记录日志可视化验收与进度"
git status --short
```

Expected: 工作区干净；提交保留在本地，**不执行 `git push`**。

---

## 完成标准

- [ ] `docker compose config --quiet` 通过，Loki / Alloy 正常启动且不暴露宿主端口。
- [ ] 管理员调用 `GET /api/v1/admin/logs` 返回 `entries` / `has_more` / `next_to`，字段为 snake_case。
- [ ] 教师 / 学生 / 未登录分别得到 403 / 403 / 401。
- [ ] `/admin/logs` 页面可筛选、看详情、复制 trace_id、自动刷新、加载更早。
- [ ] Loki 停止时页面显示错误，应用其他功能不受影响。
- [ ] 单元测试、集成测试、前端测试与 `npm run build` 全部通过。
- [ ] 证据文档与进度看板已更新；所有提交仅在本地，未推送 GitHub。
