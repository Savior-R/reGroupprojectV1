# 2026-12-13 M10 单机轻量搜索同步（search-lite）

## 1. 背景

M10 原同步链路为 Elasticsearch + Kafka（KRaft）+ Kafka Connect + Debezium +
独立 `search-indexer` 容器。单机同时运行 app / PostgreSQL / Redis / MinIO /
AI / ES / Kafka / Connect / indexer 时内存和 CPU 压力过大，搜索同步明显卡顿。
需求：提供可削减的同步方式，同时保留原 CDC 链路作为可选项。

## 2. 方案

新增 `search-lite` 模式：只启动 Elasticsearch，同步由 app 内
`SearchRebuildScheduler` 定时全量重建别名索引，不启动 Kafka / Connect /
Debezium / 独立 indexer。

- 配置默认关闭：`M10_REBUILD_ENABLED=false`，不影响现有部署。
- 启用后按 `M10_REBUILD_INTERVAL`（默认 30 分钟）重建；首次在
  `M10_REBUILD_INITIAL_DELAY`（默认 60 秒）后执行。
- `M10_REBUILD_TYPES` 可只重建部分类型（course / task / report / question /
  template），默认全部。
- 每个类型写新物理索引 → 原子切换别名 → 清理已脱离别名的旧物理索引，
  避免定时重建累积磁盘。
- 搜索读取、权限过滤、API / DTO、索引 mapping 均不变。

原 CDC 链路保持原样：使用 `--profile search` 启动 ES + Kafka + Connect +
connect-init + search-indexer。两种模式互斥使用；`search-lite` 通过
`scripts/compose.search-lite.yml` 启用，文档已写明不要与 `search` 同时启动。

## 3. 改动文件

- `server/src/main/java/com/shijiangtai/m10search/infrastructure/config/SearchRebuildProperties.java`
- `server/src/main/java/com/shijiangtai/m10search/infrastructure/rebuild/SearchRebuildScheduler.java`
- `server/src/main/java/com/shijiangtai/m10search/infrastructure/config/M10SearchConfig.java`
- `server/src/main/java/com/shijiangtai/m10search/application/SearchIndexPort.java`
- `server/src/main/java/com/shijiangtai/m10search/application/index/SearchIndexerService.java`
- `server/src/main/java/com/shijiangtai/m10search/infrastructure/elasticsearch/ElasticsearchSearchIndex.java`
- `server/src/main/resources/application.yml`
- `server/src/test/java/com/shijiangtai/m10search/infrastructure/rebuild/SearchRebuildSchedulerTest.java`
- `docker-compose.yml`
- `scripts/compose.search-lite.yml`（新增）
- `infra/search/README.md`、`docs/design/18-M10-全局搜索.md`

## 4. 启动方式

```bash
docker compose -f docker-compose.yml -f scripts/compose.demo.yml \
  -f scripts/compose.search-lite.yml --profile search-lite up -d
```

只启动 ES 与 app；不启动 Kafka / Connect / indexer。原 CDC：

```bash
docker compose -f docker-compose.yml -f scripts/compose.demo.yml \
  --profile search up -d elasticsearch kafka connect connect-init search-indexer
```

## 5. 验证

| 项目 | 结果 |
|---|---|
| 后端 `compileJava`（gradle 容器） | 通过 |
| M10 测试 `gradle test --tests 'com.shijiangtai.m10search.*'` | 通过（含新增 scheduler UT） |
| `docker compose ... --profile search-lite config` | 通过，app 得到 `M10_REBUILD_ENABLED=true` 且依赖 ES healthy |
| 完整 ES 运行时冒烟 | 未执行（未重启当前验收栈） |

## 6. 代价与边界

- 同步延迟 = 重建周期 + 重建耗时，不是实时；适合单机演示 / 小数据量。
- 每次重建会占用 ES CPU / IO；10M 深分页 demo 不建议使用。
- 若后续需要更细的增量，可在 `SearchIndexPort` 后增加基于 `updated_at` 的
  轮询或 PostgreSQL outbox；本轮未引入新表 / 迁移。
- 回滚：设置 `M10_REBUILD_ENABLED=false` 并回到 `search` profile；代码默认关闭。
