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

## 深分页 / 10M 演示

- 搜索 `page * size <= 10,000` 使用普通页码；超过后 API 返回 `next_cursor`，下一请求带 `cursor`，后端用 `search_after`（排序 `_score` / `updated_at` / `id`）。
- 生成 10,000,000 条合成课程：

```bash
./scripts/seed-deep-search.sh              # 默认 1000 万
./scripts/seed-deep-search.sh 100000       # 先小规模验证
```

或使用 Compose：

```bash
docker compose -f docker-compose.yml -f scripts/compose.demo.yml \
  --profile deep-search run --rm deep-search-seed
```

- 10M 演示建议：
  - `M10_ES_JAVA_OPTS="-Xms2g -Xmx2g"`，确保磁盘足够；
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
