# 2026-12-15 根据日志恢复数据库（WAL + 基础备份 PITR）

> 执行人：Foundation Owner（M1）　日期：2026-12-15　环境：WSL2 / Docker Desktop，PostgreSQL 18.6
> 范围：`docker-compose.yml`、`scripts/dev.sh`、`infra/backup/**`、`docs/design/19-*`、`docs/design/12`、`docs/design/16`、`.gitignore`
> 授权：当前使用者在 2026-12-15 确认采用方案 A（PostgreSQL WAL 归档 + 基础备份 + 时间点恢复），其余角色拆分 / 日志迁移 / 数据大屏以后再说。

## 1. 背景

课程要求“根据日志恢复数据库数据”。现有应用运行日志 / 登录审计 / 课程审计表只记录摘要，无法重建数据；
PostgreSQL 自身的 WAL（重做日志）才是可恢复数据库的日志。本轮开启 WAL 归档并实现：

- `archive_mode=on` + `archive_timeout=60s` + `archive_command` 把 WAL 段归档到独立目录 `backups/pg-wal`；
- `pg_basebackup` 物理基础备份到 `backups/base/<UTC 时间戳>`；
- 恢复脚本解压基础备份、写入 `recovery.signal` / `restore_command` / `recovery_target_time`，
  在独立临时容器重放 WAL 到目标时间并 promote，校验后自动清理。

## 2. 变更文件

| 文件 | 变更 |
|---|---|
| `docker-compose.yml` | postgres 增加 `archive_mode=on` / `archive_timeout=60s` / `archive_command`；挂载 `./backups/pg-wal` 与 `./backups/base`；新增一次性 `postgres-wal-init` 修正归档目录权限 |
| `scripts/dev.sh` | 增加 `backup` / `restore-time` / `verify-recovery` / `demo-recovery` 子命令；启动前确保备份目录存在且归档目录可写 |
| `infra/backup/lib.sh` | compose / psql / 等待 WAL 归档等共享函数 |
| `infra/backup/backup-base.sh` | 容器内本地 socket 执行 `pg_basebackup -Ft -z -X stream --checkpoint=fast` |
| `infra/backup/restore-to-time.sh` | 基础备份 + WAL 时间点恢复到临时容器（默认 127.0.0.1:5433），支持 `--check` / `--assert` / `--keep` |
| `infra/backup/verify-recovery.sh` | 校验保留的恢复实例（库大小、表数量、Flyway 版本或自定义 SQL） |
| `infra/backup/demo-log-recovery.sh` | 误删 → WAL 重放恢复演示 |
| `infra/backup/README.md` | 操作手册 / 恢复流程 / 限制 / 清理 / 故障排查 |
| `.gitignore` | 忽略 `backups/` |
| `docs/design/19-数据库备份与恢复.md` | 新增设计文档；`12` §16、`16` §2、`docs/design/README.md` 索引同步更新 |

未改任何业务模块代码、API、数据库表或迁移。

## 3. 验证记录（实际执行）

| 步骤 | 命令 | 结果 |
|---|---|---|
| Compose 配置 | `docker compose -f docker-compose.yml config -q` | 通过 |
| 启动 postgres | `docker compose -f docker-compose.yml up -d postgres` | `shijiangtai-postgres-1` healthy；`SHOW archive_mode` = `on` |
| 基础备份 | `infra/backup/backup-base.sh --tag smoke` / `bash scripts/dev.sh backup --tag cli-smoke` | 通过；生成 `base.tar.gz`（约 12 MB）与 `pg_wal.tar.gz` |
| 端到端演示 | `infra/backup/demo-log-recovery.sh` | 通过（见下方输出摘要） |
| 保留实例校验 | `restore-to-time.sh ... --keep` + `verify-recovery.sh` | 通过：`shijiangtai_demo` 12 MB、53 张用户表、Flyway 版本 902 |
| 清理 | `docker ps -a --filter name=shijiangtai-recovery-` / `docker volume ls` | 无残留（演示与手工清理完成） |

### 3.1 演示输出摘要（2026-12-15 07:15:48—07:16:13 UTC）

```text
1/5 创建基础备份（写入演示数据之前）→ 20261215_071549_demo
2/5 写入事故前记录（ops.recovery_demo_records / marker-before-accident）
    WAL 已归档：000000010000000400000004
3/5 恢复目标时间（事故前）：2026-12-15 07:15:58.365609+00
4/5 模拟事故：删除事故前记录，写入 created-after-accident
    WAL 已归档：000000010000000400000005
    当前库状态（事故后）：仅存在 created-after-accident
5/5 按 WAL 恢复到事故前时间点
    WAL 重放日志：
      redo starts at 4/3000028
      consistent recovery state reached at 4/3000120
      recovery stopping before commit of transaction 87805, time 2026-12-15 07:15:59.814107+00
      selected new timeline ID: 2
      archive recovery complete
      database system is ready to accept connections
    校验结果：marker-before-accident 恢复存在，created-after-accident 不存在
    恢复断言通过
清理演示表 ops.recovery_demo_records（保留基础备份与 WAL 归档）
演示通过：事故前记录已通过 WAL 重放恢复，事故后记录被回退。
```

### 3.2 说明

- 恢复实例为独立临时容器（5433 端口），未覆盖运行中的 postgres；原 `shijiangtai_demo` 数据在演示后保持事故后状态（演示表已删除）。
- 恢复范围是整个 PostgreSQL 集群（所有库 / schema / 表 / 序列 / 角色 / Flyway 历史）；目标时间之后的写入会回退。
- 默认 `pg_hba.conf` 只允许本机 replication 连接，因此 `pg_basebackup` 在 postgres 容器内通过本地 socket 以 postgres 用户执行，未放宽 `pg_hba.conf`。
- 未覆盖：MinIO 文件、Elasticsearch 索引、Redis；定时备份调度、异地归档、备份失败告警未实现。
- 本地生成的基础备份与 WAL 归档位于 `backups/`（已 gitignore），不作为提交内容。
