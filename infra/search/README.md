# M10 搜索基础设施

> 设计：[18 M10 全局搜索](../../docs/design/18-M10-全局搜索.md)
> 需求：[M10 全局搜索](../../docs/requirements/M10-全局搜索.md)

本目录只放 Elasticsearch / Kafka Connect / Debezium 的部署资产；业务代码在
`server/src/main/java/com/shijiangtai/m10search/**`，前端在 `frontend/src/views/search/**`。

## 组成

| 目录 / 文件 | 作用 |
|---|---|
| `elasticsearch/Dockerfile` | ES 8.15.3 + IK 中文分词 + pinyin 插件；同义词词典随镜像挂载 |
| `elasticsearch/config/analysis/education-synonyms.txt` | 教育术语同义词（试讲 / 结构化面试 / 教案 / 课堂） |
| `connect/postgres-connector.json` | Debezium PostgreSQL Connector 模板；只采集 M10 需要的表 / 列 |
| `connect/register.py` | 用环境变量填充数据库名 / 凭据后注册 Connector |

## 启动

> 快捷入口：`bash scripts/dev.sh up --search`（完整 CDC）、`--search-lite`（仅 ES + app 定时重建）、`--search-embedded`（ES + 内嵌 Debezium）；`--no-search` 关闭。启动脚本会把模式保存到 `.run/search-mode`，后续 `status` / `logs` / `down` 自动沿用。


搜索服务在 Compose 的 `search` profile 下，默认不启动：

```bash
# 首次会构建 ES 镜像并下载 IK / 拼音插件
docker compose --profile search up -d elasticsearch kafka connect connect-init

# app 启动后再启动 indexer（indexer 依赖 app healthy 以复用已迁移的 schema）
docker compose --profile search up -d search-indexer
```

demo 数据库由 `scripts/compose.demo.yml` 覆盖为 `shijiangtai_demo`；本地验收：

```bash
./scripts/dev.sh up
docker compose -f docker-compose.yml -f scripts/compose.demo.yml --profile search up -d
```

`search-indexer` 每次启动会先执行全量重建（Compose 设 `M10_INDEXER_REINDEX_ON_START=true`），
不依赖 Debezium 初始快照即可搜索；重建完成后再启动 Kafka listener，Connector 注册后
CDC 增量继续生效。生产可把该变量设为 `false`，只依赖 Connector 的 initial snapshot。

## 内嵌 Debezium（search-embedded，推荐单机实时同步）

Debezium 以 Embedded Engine 的形式运行在一个 Java 进程内，直接读 PostgreSQL
逻辑复制槽，写 Elasticsearch；不需要 Kafka broker，也不需要 Kafka Connect。

```bash
docker compose -f docker-compose.yml -f scripts/compose.demo.yml \
  --profile search-embedded up -d
```

- 启动的服务：`elasticsearch` + `search-embedded-indexer`（默认其他服务照常）。
- 不启动：`kafka`、`connect`、`connect-init`、`search-indexer`。
- 首次启动会做 Debezium initial snapshot；之后从 WAL 增量同步，延迟通常在秒级。
- offset / schema history 存在 `search-embedded-data` 卷的 `/data` 下；保留该卷
  即可重启后继续增量，丢失则下一次以 `initial` 重新 snapshot（幂等 upsert）。
- 与 `search` profile 互斥使用；不要同时启动 Connect 与 embedded engine，否则
  同一批变更会被索引两次，并额外消耗 WAL / CPU。
- `M10_EMBEDDED_SNAPSHOT_MODE=no_data` 可跳过 initial snapshot，适合已有索引的
  大库；此时需自行确保索引已由重建接口 / search-lite 初始化。
- 10M 深分页 demo 首次 snapshot 会写 1000 万条课程，时间与 ES 负载都较高；
  建议先用 `no_data` 或使用 search-lite 的全量重建，再切 embedded 增量。
- 相关环境变量：`M10_EMBEDDED_DB_*`、`M10_EMBEDDED_SLOT`、
  `M10_EMBEDDED_PUBLICATION`、`M10_EMBEDDED_SNAPSHOT_MODE`、
  `M10_EMBEDDED_DATA_DIR`、`M10_EMBEDDED_JAVA_OPTS`（默认 `-Xmx512m`）。

运行在 app 内（不额外起 indexer 容器）也可以：给 app 设置
`M10_EMBEDDED_ENABLED=true` 与对应的 `M10_EMBEDDED_DB_*`，并确保
`M10_INDEXER_ENABLED=false`。单机更省一个 JVM，但复制槽消费者会跟 Web 实例绑定；
多实例部署时只允许一个实例启用。

## 单机轻量同步（search-lite）

如果 Kafka + Connect + Debezium + indexer 在一台机器上占用过高，可只启动 ES，
由 app 内的 `SearchRebuildScheduler` 定时全量重建别名索引：

```bash
docker compose -f docker-compose.yml -f scripts/compose.demo.yml \
  -f scripts/compose.search-lite.yml --profile search-lite up -d

# 只启动 app + ES 时也可以手动触发一次
curl -X POST -H "X-Internal-Token: $M1_INTERNAL_TOKEN" \
  http://localhost:8090/internal/search/reindex
```

- 启动的服务：`elasticsearch` + `app`（以及 postgres / redis / minio / ai 等默认服务）。
- 不启动：`kafka`、`connect`、`connect-init`、`search-indexer`。
- 同步方式：`M10_REBUILD_INTERVAL`（默认 `PT30M`）到期后，按
  `M10_REBUILD_TYPES`（默认全部：course / task / report / question / template）
  逐个重建；写新物理索引后原子切换别名，切换成功再清理旧物理索引。
- 首次重建在 app 启动 `M10_REBUILD_INITIAL_DELAY`（默认 `PT60S`）后开始；
  小数据量可调到 `PT30S`，大数据量建议先用 `M10_REBUILD_TYPES=course` 分批验证。
- 代价：同步不是实时的，最长延迟约一个重建周期 + 重建耗时；搜索 / 权限 / API
  契约与 CDC 模式完全一致。数据量很大（如 10M 深分页 demo）不建议使用本模式。
- 原 CDC 链路仍用 `--profile search` 启动，两种模式不要同时开；若同时开，CDC
  的实时更新会被定时全量重建覆盖到重建时刻的数据库状态，且资源占用更高。

资源对比（仅搜索链路，量级参考）：

| 模式 | 常驻容器 | 参考内存 |
|---|---|---|
| `search`（CDC） | ES + Kafka + Connect + indexer | ES 1 GB + Kafka 0.25—1 GB + Connect 0.5 GB + indexer 0.4 GB |
| `search-embedded` | ES + 一个内嵌 Debezium 的 JVM | ES 0.5—1 GB + indexer 0.5—0.7 GB |
| `search-lite` | ES + app 内调度 | ES 0.5—1 GB（无额外 JVM） |

单机进一步压低占用：

```bash
M10_ES_JAVA_OPTS="-Xms512m -Xmx512m" \
M10_KAFKA_HEAP_OPTS="-Xms256m -Xmx256m" \
M10_CONNECT_HEAP_OPTS="-Xms256m -Xmx384m" \
M10_INDEXER_JAVA_OPTS="-Xmx384m" \
docker compose --profile search up -d
```

`search-lite` 模式下只需关注 `M10_ES_JAVA_OPTS`。

## 重建索引

```bash
# 全部对象
curl -X POST -H "X-Internal-Token: $M1_INTERNAL_TOKEN" \
  http://localhost:8090/internal/search/reindex

# 单个对象
curl -X POST -H "X-Internal-Token: $M1_INTERNAL_TOKEN" \
  "http://localhost:8090/internal/search/reindex?type=course"
```

重建写入新的物理索引，完成后原子切换别名（`course_v1` 等），搜索在切换瞬间可见。
旧物理索引保留用于回滚，可按需清理。

重建对课程表使用 keyset 分页批量组装 + ES `_bulk`；10M 数据不再逐行发 SQL / HTTP。

## 深分页 / demo 数据档位

- 搜索 `page * size <= 10,000` 使用普通页码；超过后 API 返回 `next_cursor`，下一请求带 `cursor`，后端用 `search_after`（排序 `_score` / `updated_at` / `id`）。
- 日常 demo 只需少量数据；合成课程按档位生成，默认不再生成 1000 万条：

```bash
./scripts/search-demo.sh status   # 查看合成课程 / ES 文档量
./scripts/search-demo.sh clean    # 删除全部 DEMO-DEEP-*，回到标准 demo 数据
./scripts/search-demo.sh small    # 10,000 条，ES 512 MB
./scripts/search-demo.sh medium   # 100,000 条，ES 1 GB
./scripts/search-demo.sh large    # 1,000,000 条，ES 1.5 GB
./scripts/search-demo.sh 10m      # 10,000,000 条，ES 2 GB（显式性能测试）
```

`search-demo.sh` 会先按批删除旧合成课程，再写入目标数量；app 健康时自动重建
course 索引并清理旧物理索引，只删除 `DEMO-DEEP-*`，不动真实课程。

- 10M 档建议：
  - `M10_ES_JAVA_OPTS="-Xms2g -Xmx2g"`，确保磁盘足够；
  - `POSTGRES_SHARED_BUFFERS=1GB`、`POSTGRES_MAINTENANCE_WORK_MEM=512MB` 加速生成；
  - 若深页检索超过默认 10 秒，调大 `M10_ES_READ_TIMEOUT=PT30S`；
  - `M10_DEBEZIUM_SNAPSHOT_MODE=no_data`，由 `search-indexer` 启动全量重建，避免 Connector 重复 snapshot；
  - 首次重建后把 `M10_INDEXER_REINDEX_ON_START` 设为 `false`，避免每次重启重跑。
- 深分页游标不支持任意跳页；前端在 result window 后使用“上一页 / 下一页”。

## 索引 / topic

- 索引别名：`course_v1`、`task_v1`、`report_v1`、`question_v1`、`template_v1`
- Debezium topic 前缀：`shijiangtai`
- 源表：`m2_course.courses` / `course_teachers` / `course_majors`、
  `m3_classroom.tasks` / `task_assignments`、`m4_eval.evaluations` / `issues`、
  `m5_question.questions` / `categories`、`m6_training.training_templates` / `training_records`
- `column.exclude.list` 已排除答案要点、材料 / 场景配置、报告正文以外的敏感字段；
  report body 由 indexer 从 PostgreSQL 只读组装，topic 不携带全文。

## 版本覆盖

| 变量 | 默认值 |
|---|---|
| `M10_ES_IMAGE` | `docker.elastic.co/elasticsearch/elasticsearch` |
| `M10_ES_VERSION` | `8.15.3` |
| `M10_ES_JAVA_OPTS` | `-Xms1g -Xmx1g`（10M demo 建议 2g） |
| `M10_SEARCH_MAX_RESULT_WINDOW` | `10000`（超过后使用 `next_cursor`） |
| `M10_DEBEZIUM_SNAPSHOT_MODE` | `initial`（10M demo 可设 `no_data`） |
| `M10_KAFKA_IMAGE` | `apache/kafka:3.9.1` |
| `M10_DEBEZIUM_IMAGE` | `quay.io/debezium/connect:3.7.1.Final` |
| `M10_CONNECT_INIT_IMAGE` | `python:3.12-alpine` |

ES 插件版本必须与 `M10_ES_VERSION` 完全一致；镜像通过
`https://get.infini.cloud/elasticsearch/analysis-{ik,pinyin}/<version>` 安装。
