# 2026-12-15 M4 评测队列从 Redis Streams 迁移到 Kafka

> 执行人：当前使用者（M1 / Foundation，依用户明确指令跨 M4 / Python AI 实施）　日期：2026-12-15
> 环境：WSL2 / Docker Desktop；PostgreSQL 18.6；Kafka 3.9.1（KRaft）；Python 3.12 / aiokafka 0.15.0
> 授权：用户 2026-12-15 明确要求「M4 评测队列改 Kafka，Kafka 加入默认核心栈」。
> 契约文档：`docs/design/02 §7`（Kafka 评测队列协议）、`06 §5.1`、`00`、`01`、`10`、`13`、`14`、`implementation/05`、`08`

## 1. 实现摘要

### 1.1 契约

- Broker：Kafka（KRaft 单节点 `kafka:9092`），**加入默认核心栈**（不再是 `search` profile 专属），同时供 M10 搜索 CDC 复用。
- Topic：`evaluation.jobs`（任务）+ `evaluation.dead`（死信，保留 30 天）；由 `kafka-init` 一次性服务预建，broker 亦允许自动创建。
- Consumer group：`eval-workers`；消息 key：`evaluation_id`；value：UTF-8 JSON snake_case：
  `job_id` / `evaluation_id` / `source_type` / `source_id` / `session_id` / `attempt`（整数）/ `published_at`；死信增加 `reason`（无原因为空字符串）。
- worker 手动提交 offset（`enable_auto_commit=false`）：仅在 `DONE` / `STALE` / 无效消息丢弃后 commit；回调失败或未知异常不提交该 offset；Java `evaluation_jobs` 调度器继续按 15 / 60 / 180 秒退避与 10 分钟 stale 规则重投，超过 3 次写入 `evaluation.dead` 并标记 `failed` / `partial`。

### 1.2 Java（M4）

- 删除 `RedisEvaluationQueue` 与 `RedisEvaluationQueueTest`。
- 新增 `m4eval/infrastructure/config/M4KafkaProperties.java`（`m4.eval.kafka.*`：`bootstrap-servers` / `jobs-topic` / `dead-topic`）。
- 新增 `m4eval/infrastructure/queue/KafkaEvaluationQueue.java`：
  - 实现 `EvaluationQueue`；懒加载 `KafkaProducer`（`acks=all`、`enable.idempotence=true`、`max.block.ms=5000`、StringSerializer）；
  - key = `evaluation_id`；JSON 序列化（attempt 为数字）；异步发送失败仅日志（job 保持 queued，调度器重投）；
  - `@PreDestroy` 关闭 producer；支持测试注入 mock Producer。
- `application.yml` 新增 `m4.eval.kafka.*` 配置；`EvaluationQueue` / `EvaluationJob` / `EvaluationJobScheduler` 注释同步。
- 新增 `KafkaEvaluationQueueTest`（topic / key / JSON 字段 / DLQ reason / producer 配置 / 默认值）。

### 1.3 Python worker

- `ai/app/worker/consumer.py` 重写为 `aiokafka.AIOKafkaConsumer` 消费者：
  - 构造 topic `evaluation.jobs`；`group_id=eval-workers`；`enable_auto_commit=false`；`auto_offset_reset=earliest`；`max_poll_records=batch_size`；
  - `getmany` 批量拉取；按分区追踪 offset，连续成功后 `commit` 下一个 offset；失败 offset 停留不越过失败消息；
  - JSON 解析与 `JobMessage` 校验；无效消息丢弃并 commit；`CallbackError`/未知异常/非预期 outcome 不推进 commit；
  - 保留 `worker_concurrency` 并发执行（Semaphore）。
- `ai/app/worker/config.py`：`redis_url` / `stream` / `dead_stream` / `reclaim_*` / `max_deliveries` → `kafka_bootstrap_servers` / `kafka_topic` / `kafka_dead_topic` / `auto_offset_reset` 等。
- `ai/pyproject.toml`：移除 `redis`，新增 `aiokafka>=0.11,<1.0`。
- `ai/app/worker/main.py` 启动日志改 `topic=`。
- 测试：`test_worker_consumer.py` 重写为 FakeConsumer 覆盖成功 commit / stale commit / 回调失败不越过失败 offset / 无效消息丢弃 / `getmany` 批量 / bytes 解码；`test_contract_fixtures.py` fixture `attempt` 改为整数并改名为 Kafka fixture 校验。

### 1.4 Compose / 启动脚本

- `docker-compose.yml`：
  - `kafka` 移除 `profiles: ["search"]`，成为默认核心服务；新增 `KAFKA_AUTO_CREATE_TOPICS_ENABLE=true`；
  - 新增一次性 `kafka-init` 预建 `evaluation.jobs` 与 `evaluation.dead`（dead `retention.ms=2592000000`）；
  - `eval-worker`：移除 `REDIS_URL` 与 redis 依赖，增加 `KAFKA_BOOTSTRAP_SERVERS=kafka:9092` / `KAFKA_TOPIC` / `CONSUMER_GROUP`，依赖 `kafka` healthy + `kafka-init` completed；
  - `app`：增加 `M4_KAFKA_BOOTSTRAP_SERVERS=kafka:9092` / topic 配置，依赖 `kafka` healthy + `kafka-init` completed；
  - `redis` 保留（M3 WebSocket ticket、M1 OAuth state 等短时存储不受影响）。
- `scripts/compose.search-lite.yml` / `scripts/README.md` / `infra/search/README.md` 注释同步：Kafka 为核心服务，搜索三模式共享。

## 2. 验证

| 项目 | 命令 / 方式 | 结果 |
|---|---|---|
| Java M4 定向测试 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m4eval.*'` | 通过（`BUILD SUCCESSFUL`；含新增 `KafkaEvaluationQueueTest`） |
| Java 全量回归 | `docker compose --profile test run --rm test` | **1436 tests / 0 failed / 0 errors / 6 skipped**（212 test classes，`BUILD SUCCESSFUL`，7m19s） |
| Python 全量测试 | 本地 `ai/.venv` + `/tmp/ai-kafka-test` 副本（排除 `.env`）：`pytest -q -p no:cacheprovider` | **115 passed, 3 skipped** |
| Compose 配置 | `docker compose -f docker-compose.yml -f scripts/compose.demo.yml -f docker-compose.override.yml config -q` | 通过 |
| 运行时重建启动 | `bash scripts/dev.sh up --build` | `app` / `ai` / `eval-worker` 镜像重建；`kafka` healthy；`kafka-init` exited 0；`app` healthy；eval-worker 启动 |
| Kafka topic 检查 | `kafka-topics.sh --describe --topic evaluation.jobs / evaluation.dead` | 均存在：1 partition / RF 1；`evaluation.dead` 配置 `retention.ms=2592000000` |
| worker 连接 | `docker compose logs eval-worker` | 已加入 group `eval-workers`，分配 `evaluation.jobs` partition 0，输出 `eval worker started ... topic=evaluation.jobs group=eval-workers bootstrap=kafka:9092` |
| Kafka 消费 / 丢弃 / commit smoke | 用 `kafka-console-producer.sh` 向 `evaluation.jobs` 发送一条无效 JSON 探针，观察 eval-worker 日志与 consumer group | worker 日志 `dropping invalid evaluation message ... offset=0`；`eval-workers` CURRENT-OFFSET=1 / LOG-END-OFFSET=1 / LAG=0（无效消息丢弃并提交 offset） |

未执行：真实完整 M4 评测流水线 E2E（真实 provider 调用 / 队列生产消费闭环）与 Kafka 积压压力测试；由 M4 单元测试 + 运行时连接/配置 smoke 覆盖。

## 3. 归属与说明

- M4 Java / Python worker / Compose / 契约文档属 AI Owner 与 Foundation；依用户 2026-12-15 明确指令跨模块实施，归属不变，待 M4 / AI Owner 追认。
- M3 WebSocket ticket 与 M1 OAuth state 继续使用 Redis；本次仅替换 M4 评测队列通道，未改业务表结构、HTTP API、回调 DTO。
