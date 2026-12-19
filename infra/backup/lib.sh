#!/usr/bin/env bash
# 备份 / 恢复脚本共享函数（日志恢复方案 A）。
set -euo pipefail

BACKUP_LIB_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$BACKUP_LIB_DIR/../.." && pwd)"
export POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-shijiangtai_dev}"
export PGPASSWORD="$POSTGRES_PASSWORD"

log() { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"; }
die() { printf '错误：%s\n' "$*" >&2; exit 1; }

# 与 docker-compose.yml 使用同一个 compose 项目（name: shijiangtai），
# 因此备份工具容器与 app / postgres 共享默认网络 shijiangtai_default。
compose() {
  docker compose -f "$ROOT/docker-compose.yml" "$@"
}

ensure_backup_dirs() {
  mkdir -p "$ROOT/backups/pg-wal" "$ROOT/backups/base" "$ROOT/backups/restore"
  # archive_command / pg_basebackup 在 postgres 容器内以 uid 999 写入这两个目录；
  # 宿主机新建目录默认 0755，需放开写权限。
  chmod 0777 "$ROOT/backups/pg-wal" "$ROOT/backups/base" 2>/dev/null || true
}

require_postgres() {
  local id
  id="$(compose ps -q postgres 2>/dev/null | head -n 1 || true)"
  [ -n "$id" ] || die "PostgreSQL 未启动。请先执行：./scripts/dev.sh up（或 docker compose up -d postgres）"
  if [ "$(docker inspect -f '{{.State.Running}}' "$id" 2>/dev/null || true)" != "true" ]; then
    die "PostgreSQL 容器未运行，请先启动：./scripts/dev.sh up"
  fi
  printf '%s\n' "$id"
}

ensure_archive_on() {
  local mode
  mode="$(compose exec -T postgres psql -U shijiangtai -d postgres -Atc 'SHOW archive_mode' 2>/dev/null | tr -d '[:space:]')"
  if [ "$mode" != "on" ]; then
    die "archive_mode=${mode:-unknown}。请用最新 docker-compose.yml 重建 postgres 容器：./scripts/dev.sh up（或 docker compose up -d --force-recreate postgres）"
  fi
}

pg_scalar() {
  local db="$1"
  local sql="$2"
  compose exec -T postgres psql -U shijiangtai -d "$db" -v ON_ERROR_STOP=1 -Atc "$sql"
}

pg_exec() {
  local db="$1"
  local sql="$2"
  compose exec -T postgres psql -U shijiangtai -d "$db" -v ON_ERROR_STOP=1 -c "$sql"
}

# 等待 pg_switch_wal() 触发的 WAL 段被 archive_command 归档。
# $1=db $2=切换前 last_archived_wal 值
wait_wal_archived() {
  local db="$1"
  local previous="$2"
  local deadline=$((SECONDS + 45))
  local current failed
  while [ "$SECONDS" -lt "$deadline" ]; do
    current="$(pg_scalar "$db" "SELECT COALESCE(last_archived_wal, '') FROM pg_stat_archiver" | tr -d '[:space:]')"
    failed="$(pg_scalar "$db" "SELECT failed_count FROM pg_stat_archiver" | tr -d '[:space:]')"
    if [ -n "$current" ] && [ "$current" != "$previous" ]; then
      if [ "${failed:-0}" -gt 0 ]; then
        log "注意：pg_stat_archiver.failed_count=${failed}，请检查历史归档失败日志"
      fi
      log "WAL 已归档：$current"
      return 0
    fi
    sleep 0.5
  done
  log "postgres 最新日志："
  compose logs --tail=20 postgres >&2 || true
  die "等待 WAL 归档超时（last_archived_wal=${current:-空}）"
}

last_archived_wal() {
  local db="$1"
  pg_scalar "$db" "SELECT COALESCE(last_archived_wal, '') FROM pg_stat_archiver" | tr -d '[:space:]'
}
