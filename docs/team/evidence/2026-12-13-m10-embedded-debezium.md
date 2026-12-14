# 2026-12-13 M10 内嵌 Debezium 实时同步（search-embedded）

## 1. 背景

用户选择方案 A：用一个同步组件直接读 PostgreSQL 变更，去掉 Kafka /
Kafka Connect / Debezium Connect 的部署，同时不做 30 分钟级别的定时全量重建。
原 CDC（`search` profile）与轻量定时模式（`search-lite`）均保留为可选项。

## 2. 实现

- 新增 `search-embedded-indexer` 服务（Compose profile `search-embedded`）：
  - 与 app 同镜像、`spring.main.web-application-type=none`；
  - 内嵌 `DebeziumEngine<ChangeEvent<String,String>>`，直接消费 PostgreSQL
    `pgoutput` 逻辑复制；
  - 事件只取主键，最终文档仍由 `SearchIndexerService.apply(SourceTable, UUID)`
    从 PostgreSQL 组装，复用现有字段白名单 / 权限过滤 / 别名写入逻辑。
- offset / schema history 使用本地文件，目录由 `M10_EMBEDDED_DATA_DIR`
  指定；Compose 挂载 `search-embedded-data` 卷，容器重启后继续增量。
- 首次启动 `snapshot.mode=initial` 做 Debezium 初始快照；可用
  `M10_EMBEDDED_SNAPSHOT_MODE=no_data` 跳过（已有索引时）。
- 与现有 Kafka indexer 互斥：`M10_EMBEDDED_ENABLED=true` 时若
  `M10_INDEXER_ENABLED=true`，启动直接失败；与 `search` / `search-lite`
  一起运行时文档明确禁止。
- 相关配置：`m10.search.embedded.*`、`M10_EMBEDDED_*`。

## 3. 改动文件

- `server/build.gradle.kts`：新增 `debezium-embedded` / `debezium-connector-postgres` /
  `debezium-storage-file` 3.7.1.Final 依赖。
- `server/src/main/java/com/shijiangtai/m10search/infrastructure/debezium/SearchEmbeddedEngine.java`
- `server/src/main/java/com/shijiangtai/m10search/infrastructure/config/SearchEmbeddedProperties.java`
- `server/src/main/resources/application.yml`
- `server/src/test/java/com/shijiangtai/m10search/infrastructure/debezium/SearchEmbeddedEngineTest.java`
- `docker-compose.yml`、`scripts/compose.demo.yml`
- `infra/search/README.md`、`docs/design/18-M10-全局搜索.md`

## 4. 验证

| 项目 | 结果 |
|---|---|
| 后端 `compileJava`（Gradle 容器） | 通过 |
| M10 定向测试（含 embedded key 映射 UT） | 通过 |
| Compose `--profile search-embedded config` | 通过；只有 `elasticsearch` + `search-embedded-indexer`，无 kafka / connect / search-indexer |
| 运行时快照 | 在 `shijiangtai_test` 库启动，Debezium `Snapshot completed`，课程文档写入 ES |
| 运行时增量 | SQL 更新课程名后约 4 秒，ES `course_v1/_doc/course:<id>` 的 `title` 同步为新值 |
| `docker compose build` | 本机 Docker credential helper 报错，未完成镜像构建；运行时用同镜像的 Gradle test 容器 `bootJar` + `java -jar` 验证 |

运行时验证后已清理：测试课程名恢复、replication slot / publication 删除、
测试容器删除、ES 停止。

## 5. 已知边界

- 首次 `initial` snapshot 会全量扫描 11 张源表。当前 demo 库有 10,000,008 门
  课程（深分页数据），快照会持续很久；此类库建议 `snapshot.mode=no_data`
  并先用现有全量重建 / search-lite 初始化索引，或使用单独的干净数据库。
- 内嵌模式不提供 Kafka DLQ；单条事件失败重试 3 次后记录错误并继续，可用
  启动重建或 search-lite 补偿。
- 复制槽消费者只能有一个活跃实例；多实例部署时只允许一个实例启用
  `M10_EMBEDDED_ENABLED`。
- offset 卷丢失会触发重新 snapshot；upsert 幂等，不会产生重复文档。

## 6. 回滚

设置 `M10_EMBEDDED_ENABLED=false` 并回到 `--profile search`（CDC）或
`search-lite`。代码默认关闭，原 `search` profile 未改动。
