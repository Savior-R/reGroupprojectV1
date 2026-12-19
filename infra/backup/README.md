# 数据库备份与 WAL 日志恢复

对应设计：[19 数据库备份与恢复](../../docs/design/19-数据库备份与恢复.md)

PostgreSQL 开启 WAL 归档后，`backups/pg-wal/` 保存重做日志，`backups/base/` 保存
`pg_basebackup` 物理基础备份。两者结合可把整个 PostgreSQL 集群恢复到任意时间点（PITR）。

## 目录

| 路径 | 说明 |
|---|---|
| `backups/pg-wal/` | WAL 归档目录（`archive_command` 写入，独立于 `postgres-data` 卷） |
| `backups/base/` | 物理基础备份（`base.tar.gz` + `pg_wal.tar.gz`） |
| `backups/restore/` | 预留的本地恢复工作目录（当前恢复数据放在临时 Docker 卷中） |
| `infra/backup/backup-base.sh` | 创建基础备份 |
| `infra/backup/restore-to-time.sh` | 基础备份 + WAL 恢复到指定时间点（独立临时实例，默认 5433） |
| `infra/backup/verify-recovery.sh` | 校验 `restore-to-time.sh --keep` 保留的恢复实例 |
| `infra/backup/demo-log-recovery.sh` | 课程验收演示：误删 → WAL 日志重放恢复 |
| `infra/backup/lib.sh` | 共享函数（compose、psql、等待 WAL 归档） |

`backups/` 已在 `.gitignore` 中忽略，不提交数据库文件。

## 前置条件

- 使用最新 `docker-compose.yml` 启动了 `postgres`（带 `archive_mode=on` 与归档目录挂载）。
- `docker-compose.yml` 的 `postgres-wal-init` 会确保 `backups/pg-wal` 对容器内 postgres 可写；
  通过 `scripts/dev.sh up` 启动时也会自动创建目录并设置权限。
- 修改过 `docker-compose.yml` 后需要重建 postgres 容器：
  `bash scripts/dev.sh up` 或 `docker compose up -d postgres`。

## 常用命令

```bash
# 1. 启动系统（会重建带 WAL 归档配置的 postgres）
bash scripts/dev.sh up

# 2. 创建基础备份（backups/base/<UTC 时间戳>[_tag]）
bash scripts/dev.sh backup
bash scripts/dev.sh backup --tag before-merge

# 3. 按 WAL 恢复到指定时间点（默认独立实例 127.0.0.1:5433，不覆盖当前库）
bash scripts/dev.sh restore-time \
  --time '2026-12-15 07:15:58.365609+00' \
  --base 20261215_071549_demo \
  --db shijiangtai_demo \
  --check "SELECT count(*) FROM m2_course.courses" \
  --assert "SELECT (SELECT count(*) FROM m2_course.courses WHERE id = '...') = 1"

# 保留恢复实例便于手工检查
bash scripts/dev.sh restore-time --time '...' --base '...' --db shijiangtai_demo --keep

# 校验保留的恢复实例（不传 --container 时取最近的恢复容器）
bash scripts/dev.sh verify-recovery --container shijiangtai-recovery-...

# 4. 一键演示：误删数据 → 用 WAL 恢复到误删前
bash scripts/dev.sh demo-recovery
# 默认在 shijiangtai_demo 演示；可指定 --db shijiangtai
```

脚本也以 `infra/backup/*.sh` 直接调用；需要 Docker 环境，且 `postgres` 服务处于运行状态。

## 恢复原理与流程

1. 解压基础备份到临时数据目录；
2. 写入 `recovery.signal` 与 `postgresql.auto.conf`：
   - `restore_command = 'cp /wal-archive/%f %p'`
   - `recovery_target_time = '<目标时间>'`
   - `recovery_target_action = 'promote'`
   - `archive_mode = off`（恢复实例不再写归档）
3. 在独立临时容器中启动 PostgreSQL，重放 `backups/pg-wal/` 中的 WAL 到目标时间；
4. `promote` 后执行 `--check` / `--assert` 校验；
5. 默认停止并删除临时容器与临时数据卷；`--keep` 则保留。

日志中应能看到 `redo starts at ...`、`recovery stopping before commit ...`、
`archive recovery complete`、`database system is ready to accept connections`。

## 恢复范围与限制

- **恢复整个 PostgreSQL 集群**：所有数据库（`shijiangtai` / `shijiangtai_demo` /
  `shijiangtai_test` 等）、schema、表、序列、角色、扩展、Flyway 历史都会回到目标时间点。
- 目标时间点之后的写入会丢失；不能恢复到第一次基础备份之前的时间。
- 需要有**目标时间之前的基础备份**，且从该基础备份到目标时间的 WAL 归档连续无缺口。
- MinIO 录像 / 帧 / 材料、Redis、Elasticsearch 索引不在 PostgreSQL WAL 内，不会被恢复；
  MinIO 文件需另行备份，ES 索引可重建。
- 恢复是整簇物理恢复；若只需要某个库/表，在恢复后的临时实例中导出即可。

## 空间与清理

- 每个 WAL 段约 16 MB；`archive_timeout=60s` 会让低写入时也周期性生成归档段。
- 查看归档状态：
  ```bash
  docker compose exec postgres psql -U shijiangtai -d postgres \
    -c "SELECT archived_count, failed_count, last_archived_wal, last_archived_time FROM pg_stat_archiver"
  ```
- 清理旧备份（先确认不再需要相应时间点）：
  ```bash
  ls -1 backups/base
  # 例如只保留最近 3 份基础备份后，可删除更早的 backups/base/<名称>
  ```
- 删除归档 WAL 前务必确认已有覆盖相应时间的基础备份；不要边运行边手工删除当前 WAL 段。
- 生产环境应把 `backups/` 同步到独立磁盘或对象存储，避免与数据库数据同盘丢失。

## 故障排查

| 现象 | 处理 |
|---|---|
| `archive_mode=off` | 用最新 `docker-compose.yml` 重建 postgres：`bash scripts/dev.sh up` |
| `pg_basebackup` 报无权限 / 无 replication 条目 | 确认通过脚本在 postgres 容器内本地 socket 执行；不要改成远程 TCP 连接 |
| 恢复卡在 `pg_is_in_recovery()=t` 或超时 | `docker logs <恢复容器>` 查看 WAL 是否缺失/目标时间早于基础备份；确认 `backups/pg-wal` 归档完整 |
| 恢复断言失败 | 检查目标时间是否落在事故前；重新查看 `--check` 输出与恢复日志的 `recovery stopping before commit ... time` |
