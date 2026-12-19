#!/usr/bin/env bash
# 创建 PostgreSQL 物理基础备份（pg_basebackup），用于 WAL + PITR 恢复。
# 产物：backups/base/<UTC 时间戳>[_tag]/base.tar.gz + pg_wal.tar.gz
set -euo pipefail

# shellcheck source=infra/backup/lib.sh
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lib.sh"

TAG=""
usage() {
  cat <<'EOF'
用法：infra/backup/backup-base.sh [--tag <名称>]

在当前运行的 PostgreSQL 上执行 pg_basebackup 物理基础备份。
WAL 归档目录（backups/pg-wal）与基础备份一起组成时间点恢复（PITR）所需数据。
输出最后一行是基础备份目录名（如 base/20261215_071500），供脚本继续引用。
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --tag)
      [ "$#" -ge 2 ] || die "--tag 需要参数"
      TAG="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      die "未知参数：$1（可用：--tag <名称> / --help）"
      ;;
  esac
done

if [ -n "$TAG" ]; then
  case "$TAG" in
    *[!A-Za-z0-9_.-]*) die "tag 只能包含字母、数字、_ . -" ;;
  esac
fi

ensure_backup_dirs
PG_ID="$(require_postgres)"
ensure_archive_on

timestamp="$(date -u +%Y%m%d_%H%M%S)"
name="${timestamp}${TAG:+_$TAG}"
dest_rel="base/$name"
dest_host="$ROOT/backups/$dest_rel"
dest_in_container="/var/lib/postgresql/base-backups/$name"

[ ! -e "$dest_host" ] || die "目标目录已存在：$dest_host"

log "创建基础备份：backups/$dest_rel（pg_basebackup）"
# 使用容器内本地 socket 与 postgres 用户执行：
# 默认 pg_hba.conf 只允许本机 replication 连接（local replication all trust）。
mkdir -p "$dest_host"
chmod 0777 "$dest_host" 2>/dev/null || true
docker exec -u postgres "$PG_ID" pg_basebackup \
  -h /var/run/postgresql -U shijiangtai -D "$dest_in_container" \
  -Ft -z -X stream -P --checkpoint=fast

[ -f "$dest_host/base.tar.gz" ] || die "基础备份未生成 base.tar.gz：$dest_host"
log "基础备份完成：$dest_host（$(du -sh "$dest_host" | cut -f1)）"
ls -lh "$dest_host"

# 最后一行输出目录名，供 demo / 自动化脚本解析。
printf '%s\n' "$dest_rel"
